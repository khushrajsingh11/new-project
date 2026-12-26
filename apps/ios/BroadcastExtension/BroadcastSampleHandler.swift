import CoreMedia
import Foundation
import ReplayKit
import WebRTC

private let relayViewAppGroup = "group.com.relayview.mobile"

final class BroadcastSampleHandler: RPBroadcastSampleHandler {
    private let session = URLSession(configuration: .ephemeral)
    private var socket: URLSessionWebSocketTask?
    private var factory: RTCPeerConnectionFactory?
    private var peer: RTCPeerConnection?
    private var capturer: RTCVideoCapturer?
    private var videoSource: RTCVideoSource?
    private var videoTrack: RTCVideoTrack?
    private var fileChannel: RTCDataChannel?
    private var pendingRemoteCandidates: [RTCIceCandidate] = []
    private var isConnected = false

    override func broadcastStarted(withSetupInfo setupInfo: [String : NSObject]?) {
        guard let defaults = UserDefaults(suiteName: relayViewAppGroup),
              let token = defaults.string(forKey: "deviceToken"),
              let base = defaults.string(forKey: "backendHTTPS"),
              let baseURL = URL(string: base),
              baseURL.scheme == "https" else {
            finishBroadcastWithError(NSError(domain: "RelayView", code: 100, userInfo: [
                NSLocalizedDescriptionKey: "Pair this iPhone in RelayView before starting screen broadcast."
            ]))
            return
        }

        defaults.set(true, forKey: "broadcastActive")
        RTCInitializeSSL()
        let encoder = RTCDefaultVideoEncoderFactory()
        let decoder = RTCDefaultVideoDecoderFactory()
        let peerFactory = RTCPeerConnectionFactory(encoderFactory: encoder, decoderFactory: decoder)
        factory = peerFactory

        let source = peerFactory.videoSource()
        let videoCapturer = RTCVideoCapturer(delegate: source)
        let track = peerFactory.videoTrack(with: source, trackId: "relayview-screen")
        videoSource = source
        capturer = videoCapturer
        videoTrack = track

        var components = URLComponents(url: baseURL, resolvingAgainstBaseURL: false)
        components?.scheme = "wss"
        guard let wsURL = components?.url else {
            finishBroadcastWithError(NSError(domain: "RelayView", code: 101, userInfo: [
                NSLocalizedDescriptionKey: "The secure RelayView signalling URL is invalid."
            ]))
            return
        }

        let task = session.webSocketTask(with: wsURL)
        socket = task
        task.resume()
        send(["type": "authenticate", "token": token])
        receiveNext()
    }

    private func receiveNext() {
        guard let socket else { return }
        socket.receive { [weak self] result in
            guard let self else { return }
            switch result {
            case .success(let message):
                let data: Data
                switch message {
                case .data(let value): data = value
                case .string(let value): data = Data(value.utf8)
                @unknown default:
                    self.receiveNext()
                    return
                }
                guard let packet = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                    self.receiveNext()
                    return
                }
                self.handle(packet)
                self.receiveNext()
            case .failure(let error):
                if !self.isConnected {
                    self.finishBroadcastWithError(error)
                }
            }
        }
    }

    private func handle(_ packet: [String: Any]) {
        switch packet["type"] as? String {
        case "authenticated":
            isConnected = true
        case "offer":
            guard let offer = packet["offer"] as? [String: Any],
                  let sdp = offer["sdp"] as? String,
                  let peerFactory = factory else { return }
            let configuration = RTCConfiguration()
            configuration.iceServers = [
                RTCIceServer(urlStrings: ["stun:stun.l.google.com:19302"])
            ]
            configuration.sdpSemantics = .unifiedPlan
            let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
            let connection = peerFactory.peerConnection(with: configuration, constraints: constraints, delegate: self)
            guard let connection else { return }
            peer = connection
            if let videoTrack {
                connection.add(videoTrack, streamIds: ["relayview-screen-stream"])
            }
            let remote = RTCSessionDescription(type: .offer, sdp: sdp)
            connection.setRemoteDescription(remote) { [weak self, weak connection] error in
                guard let self, let connection, error == nil else { return }
                self.pendingRemoteCandidates.forEach { connection.add($0) }
                self.pendingRemoteCandidates.removeAll()
                connection.answer(for: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)) { answer, answerError in
                    guard let answer, answerError == nil else { return }
                    connection.setLocalDescription(answer) { localError in
                        guard localError == nil else { return }
                        self.send([
                            "type": "answer",
                            "answer": ["type": "answer", "sdp": answer.sdp]
                        ])
                    }
                }
            }
        case "ice-candidate":
            guard let candidate = packet["candidate"] as? [String: Any],
                  let sdp = candidate["candidate"] as? String else { return }
            let mid = candidate["sdpMid"] as? String
            let line = Int32((candidate["sdpMLineIndex"] as? NSNumber)?.intValue ?? 0)
            let ice = RTCIceCandidate(sdp: sdp, sdpMLineIndex: line, sdpMid: mid)
            if let peer, peer.remoteDescription != nil {
                peer.add(ice)
            } else {
                pendingRemoteCandidates.append(ice)
            }
        case "stop-media":
            finishBroadcastWithError(NSError(domain: "RelayView", code: 105, userInfo: [
                NSLocalizedDescriptionKey: "Screen sharing was stopped from your RelayView dashboard."
            ]))
        case "session-revoked", "session-expired", "session-ended":
            finishBroadcastWithError(NSError(domain: "RelayView", code: 102, userInfo: [
                NSLocalizedDescriptionKey: "The RelayView session has ended."
            ]))
        default:
            break
        }
    }

    private func send(_ value: [String: Any]) {
        guard let socket, let data = try? JSONSerialization.data(withJSONObject: value) else { return }
        socket.send(.data(data)) { _ in }
    }

    override func broadcastPaused() {}

    override func broadcastResumed() {}

    override func broadcastFinished() {
        UserDefaults(suiteName: relayViewAppGroup)?.set(false, forKey: "broadcastActive")
        stopMedia()
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        guard sampleBufferType == .video,
              isConnected,
              let source = videoSource,
              let capturer,
              let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        let timestamp = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let timeNs = Int64(CMTimeGetSeconds(timestamp) * 1_000_000_000)
        let frame = RTCVideoFrame(
            buffer: RTCCVPixelBuffer(pixelBuffer: pixelBuffer),
            rotation: ._0,
            timeStampNs: timeNs
        )
        source.capturer(capturer, didCapture: frame)
    }

    private func stopMedia() {
        peer?.close()
        peer = nil
        pendingRemoteCandidates.removeAll()
        fileChannel?.close()
        fileChannel = nil
        videoTrack?.isEnabled = false
        videoTrack = nil
        videoSource = nil
        capturer = nil
        socket?.cancel(with: .normalClosure, reason: nil)
        socket = nil
        factory = nil
        session.invalidateAndCancel()
        UserDefaults(suiteName: relayViewAppGroup)?.set(false, forKey: "broadcastActive")
    }
}

extension BroadcastSampleHandler: RTCPeerConnectionDelegate {
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        if newState == .failed {
            finishBroadcastWithError(NSError(domain: "RelayView", code: 103, userInfo: [
                NSLocalizedDescriptionKey: "The WebRTC screen connection failed."
            ]))
        }
    }
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        send([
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
        fileChannel = dataChannel
    }
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
        if newState == .failed {
            finishBroadcastWithError(NSError(domain: "RelayView", code: 104, userInfo: [
                NSLocalizedDescriptionKey: "The screen-sharing connection was interrupted."
            ]))
        }
    }
    func peerConnection(_ peerConnection: RTCPeerConnection, didStartReceivingOn transceiver: RTCRtpTransceiver) {}
}

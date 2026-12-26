import ReplayKit

final class BroadcastSampleHandler: RPBroadcastSampleHandler {
    override func broadcastStarted(withSetupInfo setupInfo: [String : NSObject]?) {
        // The user explicitly started the broadcast using Apple's system broadcast picker.
        // WebRTC frame transport will be connected here in the next integration milestone.
    }

    override func broadcastPaused() {}

    override func broadcastResumed() {}

    override func broadcastFinished() {
        // Release the WebRTC capturer and signalling session here when integrated.
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        guard sampleBufferType == .video else { return }
        // Intentionally do not persist or transmit frames yet. Add authenticated WebRTC transport
        // only after the device has completed an approved pairing and capability grant.
    }
}

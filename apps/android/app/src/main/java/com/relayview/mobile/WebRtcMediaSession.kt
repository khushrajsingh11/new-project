package com.relayview.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.WebSocket
import org.json.JSONObject
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the phone-side WebRTC peer. The dashboard creates the offer after the
 * user has started a screen/camera source on this phone. File transfer uses a
 * reliable ordered SCTP data channel created by the dashboard.
 */
class WebRtcMediaSession(
    context: Context,
    private val socketProvider: () -> WebSocket?,
    private val onStatus: (String) -> Unit
) : PeerConnection.Observer {
    private val appContext = context.applicationContext
    private val eglBase = EglBase.create()
    private val factory: PeerConnectionFactory
    private var peer: PeerConnection? = null
    private var capturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var fileChannel: DataChannel? = null
    private val pendingRemoteIceCandidates = mutableListOf<IceCandidate>()
    private val disposed = AtomicBoolean(false)

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
    }

    fun startScreenCapture(projectionGrant: Intent) {
        stopVideoSource()
        val screenCapturer = ScreenCapturerAndroid(projectionGrant, object : android.media.projection.MediaProjection.Callback() {
            override fun onStop() {
                onStatus("Android stopped the screen-capture permission. Start sharing again to resume.")
                stopVideoSource()
            }
        })
        startCapturer(screenCapturer, isScreencast = true)
        onStatus("Screen capture is active. Now click Request screen in the laptop dashboard.")
    }

    fun startCameraCapture() {
        stopVideoSource()
        val enumerator = Camera2Enumerator(appContext)
        val deviceName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: error("No supported camera was found.")
        onStatus("Opening ${if (enumerator.isFrontFacing(deviceName)) "front" else "rear"} camera…")
        val cameraCapturer = enumerator.createCapturer(deviceName, object : CameraVideoCapturer.CameraEventsHandler {
            override fun onCameraError(errorDescription: String) {
                onStatus("Camera error: $errorDescription")
            }
            override fun onCameraDisconnected() {
                onStatus("Camera disconnected. Check whether another app is using it.")
            }
            override fun onCameraFreezed(errorDescription: String) {
                onStatus("Camera preview froze: $errorDescription")
            }
            override fun onCameraOpening(cameraName: String) {
                onStatus("Opening camera: $cameraName")
            }
            override fun onFirstFrameAvailable() {
                onStatus("Camera is capturing. Request the camera stream from your laptop.")
            }
            override fun onCameraClosed() {
                onStatus("Camera capture closed.")
            }
        }) ?: error("Could not open the selected camera.")
        try {
            startCapturer(cameraCapturer, isScreencast = false)
        } catch (error: Exception) {
            cameraCapturer.dispose()
            throw error
        }
    }

    private fun startCapturer(nextCapturer: VideoCapturer, isScreencast: Boolean) {
        check(!disposed.get()) { "Media session is closed." }
        stopVideoSource()
        val source = factory.createVideoSource(isScreencast)
        val textureHelper = SurfaceTextureHelper.create("RelayViewCapture", eglBase.eglBaseContext)
        try {
            nextCapturer.initialize(textureHelper, appContext, source.capturerObserver)
            nextCapturer.startCapture(1280, 720, 20)
        } catch (error: Exception) {
            try { nextCapturer.dispose() } catch (_: Exception) {}
            try { source.dispose() } catch (_: Exception) {}
            try { textureHelper.dispose() } catch (_: Exception) {}
            throw IllegalStateException("Could not start the camera or screen capture: ${error.message ?: "unknown capture error"}", error)
        }
        val track = factory.createVideoTrack("relayview-video", source)
        track.setEnabled(true)

        capturer = nextCapturer
        videoSource = source
        surfaceTextureHelper = textureHelper
        videoTrack = track

        // A previously established data-only session cannot add a new video
        // m-line without renegotiation. Close it so the dashboard can request
        // a fresh video offer after the source is selected.
        if (peer != null) {
            fileChannel?.unregisterObserver()
            fileChannel?.close()
            fileChannel?.dispose()
            fileChannel = null
            peer?.close()
            peer?.dispose()
            peer = null
        }
    }

    private fun stopVideoSource() {
        // Clear the field before stopCapture: stopping MediaProjection can invoke
        // its onStop callback synchronously, and that callback calls this method.
        val activeCapturer = capturer
        capturer = null
        try { activeCapturer?.stopCapture() } catch (_: Exception) {}
        activeCapturer?.dispose()
        videoTrack?.setEnabled(false)
        videoTrack?.dispose()
        videoTrack = null
        videoSource?.dispose()
        videoSource = null
        surfaceTextureHelper?.dispose()
        surfaceTextureHelper = null
    }

    fun handleSignal(message: JSONObject) {
        when (message.optString("type")) {
            "offer" -> handleOffer(message.optJSONObject("offer"))
            "ice-candidate" -> {
                val candidate = message.optJSONObject("candidate") ?: return
                val ice = IceCandidate(
                    candidate.optString("sdpMid"),
                    candidate.optInt("sdpMLineIndex"),
                    candidate.optString("candidate")
                )
                val currentPeer = peer
                if (currentPeer?.remoteDescription != null) {
                    currentPeer.addIceCandidate(ice)
                } else {
                    synchronized(pendingRemoteIceCandidates) { pendingRemoteIceCandidates.add(ice) }
                }
            }
            "answer" -> {
                val answer = message.optJSONObject("answer") ?: return
                peer?.setRemoteDescription(NoopSdpObserver(), SessionDescription(SessionDescription.Type.ANSWER, answer.optString("sdp")))
            }
        }
    }

    private fun handleOffer(offer: JSONObject?) {
        if (offer == null) return
        // The dashboard can negotiate a data-channel-only session for file transfer.
        // If a video source is active, ensurePeer also attaches its video track.
        val connection = ensurePeer()
        val remote = SessionDescription(SessionDescription.Type.OFFER, offer.optString("sdp"))
        connection.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription?) {}
            override fun onSetSuccess() {
                val queued = synchronized(pendingRemoteIceCandidates) {
                    pendingRemoteIceCandidates.toList().also { pendingRemoteIceCandidates.clear() }
                }
                queued.forEach { connection.addIceCandidate(it) }
                connection.createAnswer(object : SdpObserver {
                    override fun onCreateSuccess(answer: SessionDescription?) {
                        if (answer == null) return
                        connection.setLocalDescription(object : SdpObserver {
                            override fun onCreateSuccess(description: SessionDescription?) {}
                            override fun onSetSuccess() {
                                sendSignal(JSONObject().put("type", "answer").put("answer", JSONObject().put("type", answer.type.canonicalForm()).put("sdp", answer.description)))
                                onStatus("Live media connection negotiated. Keep RelayView open while sharing.")
                            }
                            override fun onCreateFailure(error: String?) { onStatus("Could not set the media answer: $error") }
                            override fun onSetFailure(error: String?) { onStatus("Could not set the media answer: $error") }
                        }, answer)
                    }
                    override fun onSetSuccess() {}
                    override fun onCreateFailure(error: String?) { onStatus("Could not create the media answer: $error") }
                    override fun onSetFailure(error: String?) { onStatus("Could not create the media answer: $error") }
                }, MediaConstraints())
            }
            override fun onCreateFailure(error: String?) { onStatus("Could not read the dashboard offer: $error") }
            override fun onSetFailure(error: String?) { onStatus("Could not accept the dashboard offer: $error") }
        }, remote)
    }

    private fun ensurePeer(): PeerConnection {
        peer?.let { return it }
        val servers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
        )
        val config = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        val created = factory.createPeerConnection(config, this)
            ?: error("Could not create a WebRTC peer connection.")
        peer = created
        videoTrack?.let { created.addTrack(it, listOf("relayview-stream")) }
        return created
    }

    private fun sendSignal(message: JSONObject) {
        val socket = socketProvider()
        if (socket == null || !socket.send(message.toString())) {
            onStatus("The secure signalling socket is unavailable. Reconnect RelayView and try again.")
        }
    }

    override fun onIceCandidate(candidate: IceCandidate) {
        sendSignal(
            JSONObject().put("type", "ice-candidate").put(
                "candidate",
                JSONObject()
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                    .put("candidate", candidate.sdp)
            )
        )
    }

    override fun onDataChannel(channel: DataChannel) {
        fileChannel?.unregisterObserver()
        fileChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                if (channel.state() == DataChannel.State.OPEN) {
                    onStatus("Secure file-transfer channel is ready.")
                }
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                // Phone-to-laptop is the current transfer direction. Incoming file
                // delivery is deliberately not accepted until a destination UI exists.
            }
        })
        if (channel.state() == DataChannel.State.OPEN) onStatus("Secure file-transfer channel is ready.")
    }

    suspend fun sendFile(uri: Uri, displayName: String, mimeType: String, sizeBytes: Long, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        require(sizeBytes in 1..MAX_FILE_BYTES) { "Choose a file smaller than 100 MB." }
        val channel = fileChannel ?: error("First start a screen or camera session and request it from the laptop.")
        require(channel.state() == DataChannel.State.OPEN) { "The secure file-transfer channel is not ready yet." }

        withContext(Dispatchers.IO) {
            val fileId = UUID.randomUUID().toString()
            sendText(channel, JSONObject()
                .put("type", "file-start")
                .put("id", fileId)
                .put("name", displayName.take(160))
                .put("mimeType", mimeType.take(120))
                .put("size", sizeBytes))

            val input: InputStream = appContext.contentResolver.openInputStream(uri)
                ?: error("Android could not open the selected file.")
            input.use { stream ->
                val buffer = ByteArray(FILE_CHUNK_BYTES)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_FILE_BYTES) { "The selected file exceeds the 100 MB transfer limit." }
                    while (channel.bufferedAmount() > MAX_BUFFERED_BYTES) {
                        check(channel.state() == DataChannel.State.OPEN) { "The file-transfer channel closed during upload." }
                        Thread.sleep(30)
                    }
                    val bytes = ByteArray(read)
                    System.arraycopy(buffer, 0, bytes, 0, read)
                    check(channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))) {
                        "The secure file-transfer channel closed during upload."
                    }
                    onProgress(total, sizeBytes)
                }
            }
            sendText(channel, JSONObject().put("type", "file-end").put("id", fileId))
        }
        onStatus("File sent to the laptop.")
    }

    private fun sendText(channel: DataChannel, payload: JSONObject) {
        val bytes = ByteBuffer.wrap(payload.toString().toByteArray(Charsets.UTF_8))
        check(channel.send(DataChannel.Buffer(bytes, false))) { "Could not send file-transfer metadata." }
    }

    fun stopSharing() {
        stopVideoSource()
        fileChannel?.unregisterObserver()
        fileChannel?.close()
        fileChannel?.dispose()
        fileChannel = null
        peer?.close()
        peer?.dispose()
        peer = null
        synchronized(pendingRemoteIceCandidates) { pendingRemoteIceCandidates.clear() }
        onStatus("Media sharing stopped on this phone.")
    }

    fun close() {
        if (!disposed.compareAndSet(false, true)) return
        stopSharing()
        factory.dispose()
        eglBase.release()
    }

    override fun onSignalingChange(state: PeerConnection.SignalingState) {}
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
        when (state) {
            PeerConnection.IceConnectionState.CHECKING -> onStatus("Finding a secure route to the laptop…")
            PeerConnection.IceConnectionState.CONNECTED,
            PeerConnection.IceConnectionState.COMPLETED -> onStatus("Secure media route established.")
            PeerConnection.IceConnectionState.DISCONNECTED -> onStatus("Media route disconnected. Trying to recover…")
            PeerConnection.IceConnectionState.FAILED -> onStatus("WebRTC could not find a route. This network may require a TURN relay; try another network.")
            else -> Unit
        }
    }
    override fun onIceConnectionReceivingChange(receiving: Boolean) {}
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
    override fun onAddStream(stream: org.webrtc.MediaStream) {}
    override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
    override fun onRenegotiationNeeded() {}
    override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
        if (newState == PeerConnection.PeerConnectionState.CONNECTED) onStatus("Phone and laptop are connected.")
        if (newState == PeerConnection.PeerConnectionState.DISCONNECTED || newState == PeerConnection.PeerConnectionState.FAILED) {
            onStatus("Media connection interrupted.")
        }
    }
    override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {}
    override fun onRemoveTrack(receiver: org.webrtc.RtpReceiver) {}

    private class NoopSdpObserver : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

    companion object {
        private const val FILE_CHUNK_BYTES = 16 * 1024
        private const val MAX_BUFFERED_BYTES = 512 * 1024L
        const val MAX_FILE_BYTES = 100L * 1024L * 1024L
    }
}

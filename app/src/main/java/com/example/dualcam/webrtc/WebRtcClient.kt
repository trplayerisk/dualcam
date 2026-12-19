package com.example.dualcam.webrtc

import android.content.Context
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Thin wrapper around google-webrtc that both the Remote Camera (offerer)
 * and the Monitor (answerer) activities use. No STUN/TURN servers are
 * configured on purpose: both devices are assumed to be on the same local
 * Wi-Fi network, so ICE host candidates are enough to establish the
 * connection with minimal latency.
 */
class WebRtcClient(private val context: Context) {

    companion object {
        private const val TAG = "WebRtcClient"
        private const val LOCAL_STREAM_ID = "DUALCAM_STREAM"
        private const val VIDEO_TRACK_ID = "DUALCAM_VIDEO"
        private const val AUDIO_TRACK_ID = "DUALCAM_AUDIO"
    }

    interface Events {
        fun onLocalIceCandidate(candidate: IceCandidate)
        fun onRemoteVideoTrack(videoTrack: VideoTrack)
        fun onIceConnected()
        fun onIceDisconnected()
        fun onError(message: String)
    }

    val eglBase: EglBase = EglBase.create()

    private lateinit var events: Events
    private lateinit var peerConnectionFactory: PeerConnectionFactory
    private var peerConnection: PeerConnection? = null

    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null

    private val pendingRemoteIce = ConcurrentLinkedQueue<IceCandidate>()
    private var remoteDescriptionSet = false

    fun initialize(events: Events) {
        this.events = events
        val options = PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(options)

        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    /** Starts capturing this device's own camera and renders it locally. */
    fun startLocalCapture(localRenderer: SurfaceViewRenderer, useFrontCamera: Boolean) {
        localRenderer.init(eglBase.eglBaseContext, null)
        localRenderer.setMirror(useFrontCamera)

        val enumerator = Camera2Enumerator(context)
        val deviceName = enumerator.deviceNames.firstOrNull {
            if (useFrontCamera) enumerator.isFrontFacing(it) else enumerator.isBackFacing(it)
        } ?: enumerator.deviceNames.firstOrNull()
        ?: throw IllegalStateException("Kullanılabilir kamera bulunamadı")

        val capturer = enumerator.createCapturer(deviceName, null)
        videoCapturer = capturer

        val source = peerConnectionFactory.createVideoSource(capturer.isScreencast)
        videoSource = source

        val helper = SurfaceTextureHelper.create("CaptureThread", eglBase.eglBaseContext)
        surfaceTextureHelper = helper
        capturer.initialize(helper, context, source.capturerObserver)
        capturer.startCapture(1280, 720, 30)

        val videoTrack = peerConnectionFactory.createVideoTrack(VIDEO_TRACK_ID, source)
        videoTrack.addSink(localRenderer)
        localVideoTrack = videoTrack

        val audioConstraints = MediaConstraints()
        val aSource = peerConnectionFactory.createAudioSource(audioConstraints)
        audioSource = aSource
        localAudioTrack = peerConnectionFactory.createAudioTrack(AUDIO_TRACK_ID, aSource)
    }

    fun switchCamera() {
        (videoCapturer as? CameraVideoCapturer)?.switchCamera(null)
    }

    /** Creates the PeerConnection. Call after startLocalCapture(). */
    fun createPeerConnection() {
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
        }

        val observer = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                events.onLocalIceCandidate(candidate)
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                Log.i(TAG, "ICE connection state: $state")
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> events.onIceConnected()
                    PeerConnection.IceConnectionState.DISCONNECTED,
                    PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.CLOSED -> events.onIceDisconnected()
                    else -> Unit
                }
            }

            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver.track()
                if (track is VideoTrack) {
                    events.onRemoteVideoTrack(track)
                }
            }

            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
        }

        val connection = peerConnectionFactory.createPeerConnection(rtcConfig, observer)
            ?: throw IllegalStateException("PeerConnection oluşturulamadı")
        peerConnection = connection

        localVideoTrack?.let { connection.addTrack(it, listOf(LOCAL_STREAM_ID)) }
        localAudioTrack?.let { connection.addTrack(it, listOf(LOCAL_STREAM_ID)) }
    }

    fun createOffer(onReady: (SessionDescription) -> Unit) {
        val pc = peerConnection ?: return
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), sdp)
                onReady(sdp)
            }
        }, MediaConstraints())
    }

    fun createAnswer(onReady: (SessionDescription) -> Unit) {
        val pc = peerConnection ?: return
        pc.createAnswer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), sdp)
                onReady(sdp)
            }
        }, MediaConstraints())
    }

    fun setRemoteDescription(type: SessionDescription.Type, sdp: String) {
        val pc = peerConnection ?: return
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                drainPendingIceCandidates()
            }
        }, SessionDescription(type, sdp))
    }

    fun addIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String) {
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        if (remoteDescriptionSet) {
            peerConnection?.addIceCandidate(ice)
        } else {
            pendingRemoteIce.add(ice)
        }
    }

    private fun drainPendingIceCandidates() {
        while (true) {
            val candidate = pendingRemoteIce.poll() ?: break
            peerConnection?.addIceCandidate(candidate)
        }
    }

    fun release() {
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        runCatching { eglBase.release() }
        runCatching { peerConnectionFactory.dispose() }
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) {
            Log.e(TAG, "SDP create failure: $error")
        }
        override fun onSetFailure(error: String?) {
            Log.e(TAG, "SDP set failure: $error")
        }
    }
}

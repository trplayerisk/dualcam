package com.example.dualcam

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.dualcam.databinding.ActivityMonitorBinding
import com.example.dualcam.signaling.SignalingServer
import com.example.dualcam.webrtc.WebRtcClient
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/**
 * "Ana Kamera / Monitör" rolü — fiziksel olarak Redmi Note 13 Pro 5G
 * üzerinde çalışır. Ağda kendini bir DualCam hizmeti olarak duyurur,
 * Uzak Kameranın (Honor Pad X9) bağlanıp gönderdiği WebRTC teklifini
 * kabul eder, cevap üretir ve gelen görüntü akışını büyük ekranda,
 * kendi kamerasını ise küçük bir pencerede (PiP) gösterir — Xiaomi'nin
 * orijinal Çoklu Kamera arayüzüne benzer bir düzen.
 */
class MonitorActivity : AppCompatActivity(), SignalingServer.Listener, WebRtcClient.Events {

    private lateinit var binding: ActivityMonitorBinding
    private lateinit var webRtcClient: WebRtcClient
    private lateinit var signalingServer: SignalingServer
    private var deviceName: String = "Redmi Note 13 Pro 5G"
    private var remoteVideoTrack: VideoTrack? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMonitorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        deviceName = intent.getStringExtra(RoleSelectActivity.EXTRA_DEVICE_NAME) ?: deviceName

        webRtcClient = WebRtcClient(applicationContext)
        webRtcClient.initialize(this)
        binding.remoteRenderer.init(webRtcClient.eglBase.eglBaseContext, null)

        // Monitor also shows its own camera as a small preview (front camera, like a selfie PiP).
        webRtcClient.startLocalCapture(binding.localRenderer, useFrontCamera = true)
        webRtcClient.createPeerConnection()

        binding.btnDisconnect.setOnClickListener { finish() }

        signalingServer = SignalingServer(applicationContext, deviceName, this)
        signalingServer.start()
        binding.txtStatus.text = getString(R.string.status_advertising, deviceName)
    }

    // ---- SignalingServer.Listener ----

    override fun onClientConnected(remoteName: String) {
        runOnUiThread { binding.txtStatus.text = getString(R.string.status_connected, remoteName) }
    }

    override fun onOffer(sdp: String) {
        runOnUiThread {
            webRtcClient.setRemoteDescription(SessionDescription.Type.OFFER, sdp)
            webRtcClient.createAnswer { answerSdp ->
                signalingServer.sendAnswer(answerSdp.description)
            }
        }
    }

    override fun onIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String) {
        runOnUiThread { webRtcClient.addIceCandidate(sdpMid, sdpMLineIndex, candidate) }
    }

    override fun onClientDisconnected() {
        runOnUiThread {
            remoteVideoTrack?.removeSink(binding.remoteRenderer)
            binding.txtStatus.text = getString(R.string.status_advertising, deviceName)
        }
    }

    override fun onError(message: String) {
        runOnUiThread { binding.txtStatus.text = message }
    }

    // ---- WebRtcClient.Events ----

    override fun onLocalIceCandidate(candidate: IceCandidate) {
        signalingServer.sendIceCandidate(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp)
    }

    override fun onRemoteVideoTrack(videoTrack: VideoTrack) {
        runOnUiThread {
            remoteVideoTrack = videoTrack
            videoTrack.addSink(binding.remoteRenderer)
        }
    }

    override fun onIceConnected() {
        runOnUiThread { binding.txtStatus.text = getString(R.string.status_streaming) }
    }

    override fun onIceDisconnected() {
        runOnUiThread { binding.txtStatus.text = getString(R.string.status_advertising, deviceName) }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { signalingServer.stop() }
        runCatching { webRtcClient.release() }
        runCatching { binding.remoteRenderer.release() }
        runCatching { binding.localRenderer.release() }
    }
}

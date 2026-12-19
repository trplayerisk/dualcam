package com.example.dualcam

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.dualcam.databinding.ActivityRemoteCameraBinding
import com.example.dualcam.signaling.SignalingClient
import com.example.dualcam.webrtc.WebRtcClient
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/**
 * "Uzak Kamera" rolü — fiziksel olarak Honor Pad X9 üzerinde çalışır.
 * Kendi kamerasını yakalar, ağda bir Monitör (Redmi) arar, bulduğunda
 * TCP üzerinden bağlanır ve WebRTC teklifini (offer) gönderip görüntü
 * akışını başlatır.
 */
class RemoteCameraActivity : AppCompatActivity(), SignalingClient.Listener, WebRtcClient.Events {

    private lateinit var binding: ActivityRemoteCameraBinding
    private lateinit var webRtcClient: WebRtcClient
    private lateinit var signalingClient: SignalingClient
    private var deviceName: String = "Honor Pad X9"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRemoteCameraBinding.inflate(layoutInflater)
        setContentView(binding.root)

        deviceName = intent.getStringExtra(RoleSelectActivity.EXTRA_DEVICE_NAME) ?: deviceName

        webRtcClient = WebRtcClient(applicationContext)
        webRtcClient.initialize(this)
        // Honor Pad X9 is typically pointed outward at the user, so default to the back camera.
        webRtcClient.startLocalCapture(binding.localRenderer, useFrontCamera = false)
        webRtcClient.createPeerConnection()

        binding.btnSwitchCamera.setOnClickListener { webRtcClient.switchCamera() }

        signalingClient = SignalingClient(applicationContext, deviceName, this)
        signalingClient.startDiscovery()
    }

    // ---- SignalingClient.Listener ----

    override fun onDiscovering() {
        runOnUiThread { binding.txtStatus.text = getString(R.string.status_searching) }
    }

    override fun onConnected(hostName: String) {
        runOnUiThread {
            binding.txtStatus.text = getString(R.string.status_connected, hostName)
            webRtcClient.createOffer { sdp ->
                signalingClient.sendOffer(sdp.description)
            }
        }
    }

    override fun onAnswer(sdp: String) {
        runOnUiThread {
            webRtcClient.setRemoteDescription(SessionDescription.Type.ANSWER, sdp)
        }
    }

    override fun onIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String) {
        runOnUiThread { webRtcClient.addIceCandidate(sdpMid, sdpMLineIndex, candidate) }
    }

    override fun onDisconnected() {
        runOnUiThread { binding.txtStatus.text = getString(R.string.status_waiting) }
    }

    override fun onError(message: String) {
        runOnUiThread { binding.txtStatus.text = message }
    }

    // ---- WebRtcClient.Events ----

    override fun onLocalIceCandidate(candidate: IceCandidate) {
        signalingClient.sendIceCandidate(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp)
    }

    override fun onRemoteVideoTrack(videoTrack: VideoTrack) {
        // The Remote Camera device does not display a remote track; it only sends.
    }

    override fun onIceConnected() {
        runOnUiThread { binding.txtStatus.text = getString(R.string.status_streaming) }
    }

    override fun onIceDisconnected() {
        runOnUiThread { binding.txtStatus.text = getString(R.string.status_waiting) }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { signalingClient.stop() }
        runCatching { webRtcClient.release() }
        runCatching { binding.localRenderer.release() }
    }
}

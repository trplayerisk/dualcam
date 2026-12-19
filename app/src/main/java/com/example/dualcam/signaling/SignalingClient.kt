package com.example.dualcam.signaling

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket

/**
 * Runs on the "Remote Camera" device (Honor Pad X9 role).
 * Discovers the Monitor's advertised NSD service on the local network,
 * connects to it over plain TCP, and exchanges line-delimited JSON
 * signaling messages with it.
 */
class SignalingClient(
    private val context: Context,
    private val deviceName: String,
    private val listener: Listener
) {
    interface Listener {
        fun onDiscovering()
        fun onConnected(hostName: String)
        fun onAnswer(sdp: String)
        fun onIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String)
        fun onDisconnected()
        fun onError(message: String)
    }

    companion object {
        private const val TAG = "SignalingClient"
    }

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private var socket: Socket? = null
    private var writer: BufferedWriter? = null
    private var resolving = false

    private val nsdManager: NsdManager by lazy {
        context.getSystemService(Context.NSD_SERVICE) as NsdManager
    }

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            Log.i(TAG, "Discovery started")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (!serviceInfo.serviceType.startsWith(SignalingServer.SERVICE_TYPE.trimEnd('.'))) return
            if (resolving) return
            resolving = true
            resolveService(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            Log.w(TAG, "Service lost: ${serviceInfo.serviceName}")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            Log.i(TAG, "Discovery stopped")
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            listener.onError("Arama başlatılamadı: $errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            runCatching { nsdManager.stopServiceDiscovery(this) }
        }
    }

    private fun resolveService(serviceInfo: NsdServiceInfo) {
        nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                resolving = false
                listener.onError("Çözümleme hatası: $errorCode")
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val host = serviceInfo.host.hostAddress ?: return
                val port = serviceInfo.port
                connectTo(host, port, serviceInfo.serviceName)
            }
        })
    }

    /** Starts NSD discovery for Monitor devices on the local network. */
    fun startDiscovery() {
        listener.onDiscovering()
        nsdManager.discoverServices(
            SignalingServer.SERVICE_TYPE,
            NsdManager.PROTOCOL_DNS_SD,
            discoveryListener
        )
    }

    private fun connectTo(host: String, port: Int, remoteServiceName: String) {
        scope.launch {
            try {
                runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
                val sock = Socket(host, port)
                socket = sock
                writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream()))
                send(SignalingProtocol.buildHello(deviceName))

                withContext(Dispatchers.Main) {
                    listener.onConnected(remoteServiceName.removePrefix("DualCam-"))
                }

                readLoop(sock)
            } catch (e: Exception) {
                resolving = false
                withContext(Dispatchers.Main) { listener.onError("Bağlanılamadı: ${e.message}") }
            }
        }
    }

    private suspend fun readLoop(sock: Socket) {
        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
        try {
            while (true) {
                val line = reader.readLine() ?: break
                val message = SignalingProtocol.parse(line) ?: continue
                withContext(Dispatchers.Main) { dispatch(message) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Connection ended: ${e.message}")
        } finally {
            withContext(Dispatchers.Main) { listener.onDisconnected() }
        }
    }

    private fun dispatch(message: SignalingProtocol.Message) {
        when (message) {
            is SignalingProtocol.Message.Answer -> listener.onAnswer(message.sdp)
            is SignalingProtocol.Message.Ice -> listener.onIceCandidate(
                message.sdpMid, message.sdpMLineIndex, message.candidate
            )
            SignalingProtocol.Message.Bye -> listener.onDisconnected()
            else -> Unit // client never receives hello/offer
        }
    }

    fun sendOffer(sdp: String) = send(SignalingProtocol.buildOffer(sdp))

    fun sendIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String) =
        send(SignalingProtocol.buildIce(sdpMid, sdpMLineIndex, candidate))

    private fun send(payload: String) {
        scope.launch {
            try {
                writer?.let {
                    it.write(payload)
                    it.flush()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { listener.onError("Gönderim hatası: ${e.message}") }
            }
        }
    }

    fun stop() {
        runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
        runCatching { send(SignalingProtocol.buildBye()) }
        runCatching { socket?.close() }
        scope.coroutineContext[Job]?.cancel()
    }
}

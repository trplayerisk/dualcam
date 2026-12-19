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
import java.net.ServerSocket
import java.net.Socket

/**
 * Runs on the "Monitor" device (the main camera / Redmi role).
 * Advertises a plain TCP signaling service on the local network via NSD
 * (mDNS), accepts exactly one incoming connection from a Remote Camera,
 * and exchanges line-delimited JSON signaling messages with it.
 */
class SignalingServer(
    private val context: Context,
    private val deviceName: String,
    private val listener: Listener
) {
    interface Listener {
        fun onClientConnected(remoteName: String)
        fun onOffer(sdp: String)
        fun onIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String)
        fun onClientDisconnected()
        fun onError(message: String)
    }

    companion object {
        private const val TAG = "SignalingServer"
        const val SERVICE_TYPE = "_dualcam._tcp."
    }

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var writer: BufferedWriter? = null
    private var registeredServiceName: String? = null

    private val nsdManager: NsdManager by lazy {
        context.getSystemService(Context.NSD_SERVICE) as NsdManager
    }

    private val registrationListener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
            registeredServiceName = serviceInfo.serviceName
            Log.i(TAG, "NSD service registered as ${serviceInfo.serviceName}")
        }

        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            listener.onError("NSD kayıt hatası: $errorCode")
        }

        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
            Log.i(TAG, "NSD service unregistered")
        }

        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            Log.w(TAG, "NSD unregister failed: $errorCode")
        }
    }

    /** Starts listening and advertising. Safe to call once. */
    fun start() {
        scope.launch {
            try {
                val server = ServerSocket(0)
                serverSocket = server

                withContext(Dispatchers.Main) {
                    registerNsdService(server.localPort)
                }

                Log.i(TAG, "Listening on port ${server.localPort}")
                acceptLoop(server)
            } catch (e: Exception) {
                listener.onError("Sunucu başlatılamadı: ${e.message}")
            }
        }
    }

    private fun registerNsdService(port: Int) {
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "DualCam-$deviceName"
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener)
    }

    private suspend fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            try {
                val socket = server.accept()
                clientSocket = socket
                handleClient(socket)
            } catch (e: Exception) {
                if (!server.isClosed) {
                    withContext(Dispatchers.Main) { listener.onError("Bağlantı hatası: ${e.message}") }
                }
                break
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))

        try {
            while (true) {
                val line = reader.readLine() ?: break
                val message = SignalingProtocol.parse(line) ?: continue
                withContext(Dispatchers.Main) { dispatch(message) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Client connection ended: ${e.message}")
        } finally {
            withContext(Dispatchers.Main) { listener.onClientDisconnected() }
            runCatching { socket.close() }
        }
    }

    private fun dispatch(message: SignalingProtocol.Message) {
        when (message) {
            is SignalingProtocol.Message.Hello -> listener.onClientConnected(message.deviceName)
            is SignalingProtocol.Message.Offer -> listener.onOffer(message.sdp)
            is SignalingProtocol.Message.Ice -> listener.onIceCandidate(
                message.sdpMid, message.sdpMLineIndex, message.candidate
            )
            is SignalingProtocol.Message.Answer -> Unit // server never receives an answer
            SignalingProtocol.Message.Bye -> listener.onClientDisconnected()
        }
    }

    fun sendAnswer(sdp: String) = send(SignalingProtocol.buildAnswer(sdp))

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
        runCatching { send(SignalingProtocol.buildBye()) }
        runCatching { nsdManager.unregisterService(registrationListener) }
        runCatching { clientSocket?.close() }
        runCatching { serverSocket?.close() }
        scope.coroutineContext[Job]?.cancel()
    }
}

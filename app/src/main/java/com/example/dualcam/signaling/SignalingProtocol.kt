package com.example.dualcam.signaling

import org.json.JSONObject

/**
 * Tiny line-delimited JSON signaling protocol used directly between the two
 * phones/tablets on the same local network. No external signaling server,
 * no STUN/TURN: both devices are expected to be on the same Wi-Fi, so WebRTC
 * ICE host candidates (local LAN addresses) are sufficient to connect.
 *
 * Each message is exactly one JSON object serialized on a single line
 * (org.json escapes embedded newlines inside SDP strings automatically),
 * terminated with "\n".
 */
object SignalingProtocol {

    const val TYPE_OFFER = "offer"
    const val TYPE_ANSWER = "answer"
    const val TYPE_ICE = "ice"
    const val TYPE_HELLO = "hello"
    const val TYPE_BYE = "bye"

    sealed class Message {
        data class Hello(val deviceName: String) : Message()
        data class Offer(val sdp: String) : Message()
        data class Answer(val sdp: String) : Message()
        data class Ice(val sdpMid: String?, val sdpMLineIndex: Int, val candidate: String) : Message()
        object Bye : Message()
    }

    fun buildHello(deviceName: String): String =
        JSONObject().apply {
            put("type", TYPE_HELLO)
            put("deviceName", deviceName)
        }.toString() + "\n"

    fun buildOffer(sdp: String): String =
        JSONObject().apply {
            put("type", TYPE_OFFER)
            put("sdp", sdp)
        }.toString() + "\n"

    fun buildAnswer(sdp: String): String =
        JSONObject().apply {
            put("type", TYPE_ANSWER)
            put("sdp", sdp)
        }.toString() + "\n"

    fun buildIce(sdpMid: String?, sdpMLineIndex: Int, candidate: String): String =
        JSONObject().apply {
            put("type", TYPE_ICE)
            put("sdpMid", sdpMid ?: "")
            put("sdpMLineIndex", sdpMLineIndex)
            put("candidate", candidate)
        }.toString() + "\n"

    fun buildBye(): String =
        JSONObject().apply { put("type", TYPE_BYE) }.toString() + "\n"

    /** Returns null if the line is blank or not valid JSON. */
    fun parse(line: String): Message? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val json = JSONObject(trimmed)
            when (json.optString("type")) {
                TYPE_HELLO -> Message.Hello(json.optString("deviceName", "Unknown"))
                TYPE_OFFER -> Message.Offer(json.getString("sdp"))
                TYPE_ANSWER -> Message.Answer(json.getString("sdp"))
                TYPE_ICE -> Message.Ice(
                    sdpMid = json.optString("sdpMid").ifEmpty { null },
                    sdpMLineIndex = json.optInt("sdpMLineIndex", 0),
                    candidate = json.getString("candidate")
                )
                TYPE_BYE -> Message.Bye
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }
}

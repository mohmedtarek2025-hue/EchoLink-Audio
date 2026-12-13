package com.mohamedtarek.echolink.model

import android.media.AudioFormat

enum class EchoMode {
    IDLE,
    HOSTING,
    LISTENING
}

enum class AudioQuality(
    val id: String,
    val labelAr: String,
    val specLtr: String,
    val sampleRate: Int,
    val channels: Int
) {
    LOW_LATENCY(
        id = "LOW_LATENCY",
        labelAr = "سريع",
        specLtr = "44.1 kHz Mono",
        sampleRate = 44100,
        channels = 1
    ),
    BALANCED(
        id = "BALANCED",
        labelAr = "متوازن",
        specLtr = "44.1 kHz Stereo",
        sampleRate = 44100,
        channels = 2
    ),
    HIGH(
        id = "HIGH",
        labelAr = "فائق",
        specLtr = "48 kHz Stereo",
        sampleRate = 48000,
        channels = 2
    );

    val channelInMask: Int
        get() = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO

    val channelOutMask: Int
        get() = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO

    val bytesPerSecond: Int
        get() = sampleRate * channels * 2

    companion object {
        fun fromId(id: String?): AudioQuality = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

data class PeerDevice(
    val endpointId: String,
    val name: String,
    val isConnected: Boolean = false
)

data class EchoSettings(
    val deviceName: String = android.os.Build.MODEL ?: "Android",
    val quality: AudioQuality = AudioQuality.BALANCED,
    val maxBufferMs: Int = 90,
    val volumeBoostPercent: Int = 100,
    val keepCpuAwake: Boolean = true
)

data class EchoUiState(
    val mode: EchoMode = EchoMode.IDLE,
    val statusText: String = "جاهز للاتصال الأوفلاين",
    val detailText: String = "اختر وضع البث أو الاستماع لربط الجهازين بدون إنترنت",
    val isSearching: Boolean = false,
    val isStreamingAudio: Boolean = false,
    val isMuted: Boolean = false,
    val audioLevel: Float = 0f,
    val latencyMs: Int? = null,
    val bitrateKbps: Int = 0,
    val connectedPeers: List<PeerDevice> = emptyList(),
    val discoveredHosts: List<PeerDevice> = emptyList(),
    val connectedHost: PeerDevice? = null,
    val activeQuality: AudioQuality = AudioQuality.BALANCED,
    val errorMessage: String? = null
)

object EchoProtocol {
    const val SERVICE_ID = "com.mohamedtarek.echolink.AUDIO_P2P_V1"
    const val PREFIX_CONFIG = "CFG|"
    const val PREFIX_PING = "PING|"
    const val PREFIX_PONG = "PONG|"
    const val PREFIX_STOP = "STOP"

    fun buildConfig(quality: AudioQuality): ByteArray =
        "$PREFIX_CONFIG${quality.sampleRate}|${quality.channels}|${quality.id}".toByteArray(Charsets.UTF_8)

    fun buildPing(ts: Long): ByteArray =
        "$PREFIX_PING$ts".toByteArray(Charsets.UTF_8)

    fun buildPong(ts: Long): ByteArray =
        "$PREFIX_PONG$ts".toByteArray(Charsets.UTF_8)

    fun buildStop(): ByteArray =
        PREFIX_STOP.toByteArray(Charsets.UTF_8)
}

fun ltr(text: String): String = "\u2066$text\u2069"

package com.mohamedtarek.echolink.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.app.ServiceCompat
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.mohamedtarek.echolink.model.AudioQuality
import com.mohamedtarek.echolink.model.EchoMode
import com.mohamedtarek.echolink.model.EchoProtocol
import com.mohamedtarek.echolink.model.PeerDevice
import com.mohamedtarek.echolink.model.ltr
import com.mohamedtarek.echolink.state.EchoStateHolder
import com.mohamedtarek.echolink.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

class ListenerPlaybackService : Service() {

    companion object {
        const val ACTION_START = "com.mohamedtarek.echolink.LISTENER_START"
        const val ACTION_STOP = "com.mohamedtarek.echolink.LISTENER_STOP"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var connectionsClient: ConnectionsClient

    private var playbackJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val discoveredMap = ConcurrentHashMap<String, PeerDevice>()
    private var connectedHostId: String? = null
    private var connectedHostName: String = ""
    private var streamQuality: AudioQuality = AudioQuality.BALANCED

    private val isMuted = AtomicBoolean(false)
    private val resyncFlag = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        EchoStateHolder.init(this)
        connectionsClient = Nearby.getConnectionsClient(this)

        EchoStateHolder.onConnectToHostRequested = { endpointId, hostName ->
            connectToHost(endpointId, hostName)
        }
        EchoStateHolder.onResyncRequested = {
            resyncFlag.set(true)
        }
        EchoStateHolder.onToggleMuteRequested = {
            val next = !isMuted.get()
            isMuted.set(next)
            EchoStateHolder.updateUi { it.copy(isMuted = next) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopListenerAndSelf(null)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startForegroundListener()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundListener() {
        val notification = NotificationHelper.buildServiceNotification(
            context = this,
            title = "إيكو لينك — وضع الاستماع المباشر",
            subtitle = "جاري البحث عن جهاز يبث الصوت قريباً منك",
            stopAction = ACTION_STOP,
            serviceClass = ListenerPlaybackService::class.java
        )
        ServiceCompat.startForeground(
            this,
            NotificationHelper.LISTENER_NOTIF_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )

        if (EchoStateHolder.settings.value.keepCpuAwake) {
            acquireWakeLock()
        }

        EchoStateHolder.updateUi {
            it.copy(
                mode = EchoMode.LISTENING,
                isSearching = true,
                isStreamingAudio = false,
                isMuted = false,
                discoveredHosts = emptyList(),
                connectedHost = null,
                statusText = "جاري البحث عن المذيع...",
                detailText = "تأكد أن صديقك ضغط «بث الصوت» على موبايله، وسيظهر اسمه هنا فوراً",
                errorMessage = null
            )
        }

        startDiscovery()
    }

    private fun startDiscovery() {
        val options = DiscoveryOptions.Builder()
            .setStrategy(Strategy.P2P_STAR)
            .build()

        connectionsClient.startDiscovery(
            EchoProtocol.SERVICE_ID,
            discoveryCallback,
            options
        ).addOnFailureListener { e ->
            EchoStateHolder.updateUi {
                it.copy(errorMessage = "تعذر بدء البحث القريب: ${ltr(e.localizedMessage ?: "Nearby Error")}")
            }
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            discoveredMap[endpointId] = PeerDevice(
                endpointId = endpointId,
                name = info.endpointName,
                isConnected = false
            )
            publishDiscoveredHosts()
        }

        override fun onEndpointLost(endpointId: String) {
            discoveredMap.remove(endpointId)
            publishDiscoveredHosts()
        }
    }

    private fun publishDiscoveredHosts() {
        val list = discoveredMap.values.toList()
        EchoStateHolder.updateUi { state ->
            state.copy(
                discoveredHosts = list,
                detailText = if (list.isEmpty() && state.connectedHost == null) {
                    "جاري البحث عن جهاز يبث الصوت قريباً منك..."
                } else if (state.connectedHost == null) {
                    "اضغط على اسم جهاز صديقك لبدء الاستماع فوراً"
                } else {
                    state.detailText
                }
            )
        }
    }

    private fun connectToHost(endpointId: String, hostName: String) {
        connectedHostName = hostName
        EchoStateHolder.updateUi {
            it.copy(
                statusText = "جاري الربط بـ ${ltr(hostName)}...",
                detailText = "يتم إنشاء قناة ${ltr("Wi-Fi Direct")} سريعة بدون إنترنت"
            )
        }
        val myName = EchoStateHolder.settings.value.deviceName
        connectionsClient.requestConnection(myName, endpointId, connectionLifecycleCallback)
            .addOnFailureListener { e ->
                EchoStateHolder.updateUi {
                    it.copy(
                        statusText = "فشل الاتصال",
                        errorMessage = "تعذر الاتصال بـ ${ltr(hostName)}: ${ltr(e.localizedMessage ?: "")}"
                    )
                }
            }
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, connectionInfo: ConnectionInfo) {
            connectedHostName = connectionInfo.endpointName
            connectionsClient.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                connectedHostId = endpointId
                runCatching { connectionsClient.stopDiscovery() }
                EchoStateHolder.updateUi {
                    it.copy(
                        isSearching = false,
                        connectedHost = PeerDevice(endpointId, connectedHostName, true),
                        statusText = "متصل بـ ${ltr(connectedHostName)}",
                        detailText = "تم الربط بنجاح — في انتظار تدفق الصوت المباشر"
                    )
                }
            } else {
                EchoStateHolder.updateUi {
                    it.copy(
                        statusText = "لم يكتمل الاتصال",
                        errorMessage = "تعذر تثبيت الاتصال، جرّب الضغط على اسم الجهاز مرة أخرى"
                    )
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (endpointId == connectedHostId) {
                stopAudioPlayback()
                connectedHostId = null
                EchoStateHolder.updateUi {
                    it.copy(
                        isStreamingAudio = false,
                        connectedHost = null,
                        audioLevel = 0f,
                        latencyMs = null,
                        statusText = "انقطع الاتصال بالمذيع",
                        detailText = "أعيد تشغيل البحث تلقائياً للاتصال من جديد"
                    )
                }
                startDiscovery()
            }
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> {
                    val msg = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
                    handleControlMessage(endpointId, msg)
                }
                Payload.Type.STREAM -> {
                    val stream = payload.asStream()?.asInputStream() ?: return
                    startAudioPlayback(stream)
                }
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private fun handleControlMessage(endpointId: String, msg: String) {
        when {
            msg.startsWith(EchoProtocol.PREFIX_CONFIG) -> {
                val parts = msg.removePrefix(EchoProtocol.PREFIX_CONFIG).split("|")
                val qualityId = parts.getOrNull(2)
                streamQuality = AudioQuality.fromId(qualityId)
                EchoStateHolder.updateUi {
                    it.copy(
                        activeQuality = streamQuality,
                        bitrateKbps = (streamQuality.bytesPerSecond * 8) / 1000
                    )
                }
            }
            msg.startsWith(EchoProtocol.PREFIX_PING) -> {
                val ts = msg.removePrefix(EchoProtocol.PREFIX_PING).toLongOrNull() ?: return
                runCatching {
                    connectionsClient.sendPayload(endpointId, Payload.fromBytes(EchoProtocol.buildPong(ts)))
                }
            }
            msg == EchoProtocol.PREFIX_STOP -> {
                stopListenerAndSelf("أنهى المذيع جلسة البث")
            }
        }
    }

    private fun startAudioPlayback(inputStream: InputStream) {
        stopAudioPlayback()
        val quality = streamQuality

        val minBuf = AudioTrack.getMinBufferSize(
            quality.sampleRate,
            quality.channelOutMask,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(quality.sampleRate)
                    .setChannelMask(quality.channelOutMask)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        audioTrack = track
        track.play()

        EchoStateHolder.updateUi {
            it.copy(
                isStreamingAudio = true,
                statusText = "تستمع الآن لـ ${ltr(connectedHostName)}",
                detailText = "الصوت يعمل مباشرة على سماعتك — يمكنك تعديل القوة أو المزامنة بالأسفل"
            )
        }

        playbackJob = serviceScope.launch {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val frameAlign = quality.channels * 2
            val chunkSize = ((quality.bytesPerSecond / 50) / frameAlign) * frameAlign
            val readBuffer = ByteArray(chunkSize.coerceAtLeast(1024))
            val drainBuffer = ByteArray(4096)
            var lastUiPush = 0L

            try {
                while (isActive) {
                    val settings = EchoStateHolder.settings.value
                    val maxQueuedBytes = ((quality.bytesPerSecond.toLong() * settings.maxBufferMs) / 1000L)
                        .toInt()
                        .coerceAtLeast(chunkSize * 2)

                    val available = runCatching { inputStream.available() }.getOrDefault(0)
                    if (resyncFlag.compareAndSet(true, false) || available > maxQueuedBytes) {
                        var toSkip = if (available > chunkSize) available - chunkSize else 0
                        toSkip = (toSkip / frameAlign) * frameAlign
                        while (toSkip > 0 && isActive) {
                            val skipped = inputStream.read(drainBuffer, 0, minOf(drainBuffer.size, toSkip))
                            if (skipped <= 0) break
                            toSkip -= skipped
                        }
                        if (available > maxQueuedBytes * 2) {
                            runCatching {
                                track.pause()
                                track.flush()
                                track.play()
                            }
                        }
                    }

                    val bytesRead = readAligned(inputStream, readBuffer, frameAlign)
                    if (bytesRead <= 0) break

                    val muted = isMuted.get()
                    if (muted) {
                        readBuffer.fill(0, 0, bytesRead)
                    } else {
                        val gain = settings.volumeBoostPercent / 100f
                        if (abs(gain - 1.0f) > 0.02f) {
                            applyPcmGain(readBuffer, bytesRead, gain)
                        }
                    }

                    track.write(readBuffer, 0, bytesRead, AudioTrack.WRITE_BLOCKING)

                    val now = System.currentTimeMillis()
                    if (now - lastUiPush >= 140L) {
                        lastUiPush = now
                        val level = if (muted) 0f else computeRmsLevel(readBuffer, bytesRead)
                        EchoStateHolder.updateUi { it.copy(audioLevel = level) }
                    }
                }
            } catch (_: Exception) {
                // Stream closed cleanly on disconnect
            } finally {
                runCatching { inputStream.close() }
            }
        }
    }

    private fun readAligned(stream: InputStream, buffer: ByteArray, frameAlign: Int): Int {
        val first = stream.read(buffer, 0, buffer.size)
        if (first <= 0) return first
        var total = first
        val remainder = total % frameAlign
        if (remainder != 0) {
            val need = frameAlign - remainder
            var filled = 0
            while (filled < need && total + filled < buffer.size) {
                val r = stream.read(buffer, total + filled, need - filled)
                if (r <= 0) break
                filled += r
            }
            total += filled
        }
        return (total / frameAlign) * frameAlign
    }

    private fun applyPcmGain(pcm: ByteArray, length: Int, gain: Float) {
        var i = 0
        while (i + 1 < length) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val scaled = (sample * gain).toInt().coerceIn(-32768, 32767)
            pcm[i] = (scaled and 0xFF).toByte()
            pcm[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
    }

    private fun computeRmsLevel(pcm: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSq = 0.0
        var samples = 0
        var i = 0
        while (i + 1 < length) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = abs(sample) / 32768.0
            sumSq += norm * norm
            samples++
            i += 8
        }
        if (samples == 0) return 0f
        return (sqrt(sumSq / samples).toFloat() * 2.6f).coerceIn(0f, 1f)
    }

    private fun stopAudioPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        runCatching { audioTrack?.pause() }
        runCatching { audioTrack?.flush() }
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EchoLink::ListenerWakeLock").apply {
                acquire(4 * 60 * 60 * 1000L)
            }
        }
    }

    private fun stopListenerAndSelf(infoMsg: String?) {
        EchoStateHolder.onConnectToHostRequested = null
        EchoStateHolder.onResyncRequested = null
        EchoStateHolder.onToggleMuteRequested = null

        stopAudioPlayback()
        discoveredMap.clear()
        connectedHostId = null

        runCatching { connectionsClient.stopDiscovery() }
        runCatching { connectionsClient.stopAllEndpoints() }

        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null

        EchoStateHolder.resetToIdle()
        if (!infoMsg.isNullOrBlank()) {
            EchoStateHolder.updateUi { it.copy(errorMessage = infoMsg) }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

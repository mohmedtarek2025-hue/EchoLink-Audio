package com.mohamedtarek.echolink.service

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt

class HostBroadcastService : Service() {

    companion object {
        const val ACTION_START = "com.mohamedtarek.echolink.HOST_START"
        const val ACTION_STOP = "com.mohamedtarek.echolink.HOST_STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
    }

    private data class ListenerClient(
        val endpointId: String,
        val name: String,
        val writeFd: ParcelFileDescriptor,
        val outputStream: OutputStream
    ) {
        fun closeQuietly() {
            runCatching { outputStream.close() }
            runCatching { writeFd.close() }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var connectionsClient: ConnectionsClient

    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var pingJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val pendingNames = ConcurrentHashMap<String, String>()
    private val clients = ConcurrentHashMap<String, ListenerClient>()
    private var activeQuality: AudioQuality = AudioQuality.BALANCED

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopHostAndSelf("تم إيقاف التقاط الصوت من النظام")
        }
    }

    override fun onCreate() {
        super.onCreate()
        EchoStateHolder.init(this)
        connectionsClient = Nearby.getConnectionsClient(this)
        EchoStateHolder.onDisconnectPeerRequested = { endpointId ->
            disconnectClient(endpointId)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopHostAndSelf(null)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    EchoStateHolder.updateUi {
                        it.copy(errorMessage = "لم يتم منح إذن التقاط صوت النظام")
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundHost(resultCode, resultData)
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundHost(resultCode: Int, resultData: Intent) {
        val notification = NotificationHelper.buildServiceNotification(
            context = this,
            title = "إيكو لينك — جاري بث صوت الموبايل",
            subtitle = "جاهز لاستقبال المستمعين بدون إنترنت",
            stopAction = ACTION_STOP,
            serviceClass = HostBroadcastService::class.java
        )
        ServiceCompat.startForeground(
            this,
            NotificationHelper.HOST_NOTIF_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )

        val settings = EchoStateHolder.settings.value
        activeQuality = settings.quality

        if (settings.keepCpuAwake) {
            acquireWakeLock()
        }

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = runCatching {
            projectionManager.getMediaProjection(resultCode, resultData)
        }.getOrNull()

        if (projection == null) {
            stopHostAndSelf("تعذر بدء جلسة التقاط الصوت، حاول مرة أخرى")
            return
        }

        mediaProjection = projection
        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        if (!startAudioCapture(projection, activeQuality)) {
            stopHostAndSelf("تعذر فتح مسار صوت النظام، تأكد من إذن الميكروفون")
            return
        }

        EchoStateHolder.updateUi {
            it.copy(
                mode = EchoMode.HOSTING,
                isSearching = true,
                isStreamingAudio = true,
                activeQuality = activeQuality,
                bitrateKbps = (activeQuality.bytesPerSecond * 8) / 1000,
                statusText = "جاري البث المباشر",
                detailText = "افتح أي تطبيق أغاني على موبايلك، واجعل صديقك يضغط «استماع»",
                connectedPeers = emptyList(),
                errorMessage = null
            )
        }

        startNearbyAdvertising(settings.deviceName)
        startPingLoop()
    }

    @SuppressLint("MissingPermission")
    private fun startAudioCapture(projection: MediaProjection, quality: AudioQuality): Boolean {
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(quality.sampleRate)
            .setChannelMask(quality.channelInMask)
            .build()

        val minBuffer = AudioRecord.getMinBufferSize(
            quality.sampleRate,
            quality.channelInMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return false

        val frameChunkBytes = (quality.bytesPerSecond / 50).coerceAtLeast(1024)
        val recordBufferBytes = maxOf(minBuffer * 2, frameChunkBytes * 4)

        val recorder = runCatching {
            AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(recordBufferBytes)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }

        audioRecord = recorder
        recorder.startRecording()

        captureJob?.cancel()
        captureJob = serviceScope.launch {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(frameChunkBytes)
            var lastUiPush = 0L

            while (isActive) {
                val bytesRead = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (bytesRead <= 0) {
                    if (bytesRead < 0) delay(15)
                    continue
                }

                if (clients.isNotEmpty()) {
                    val deadEndpoints = mutableListOf<String>()
                    for ((endpointId, client) in clients) {
                        try {
                            client.outputStream.write(buffer, 0, bytesRead)
                        } catch (_: Exception) {
                            deadEndpoints.add(endpointId)
                        }
                    }
                    for (deadId in deadEndpoints) {
                        removeClient(deadId)
                    }
                }

                val now = System.currentTimeMillis()
                if (now - lastUiPush >= 140L) {
                    lastUiPush = now
                    val level = computeRmsLevel(buffer, bytesRead)
                    EchoStateHolder.updateUi { state ->
                        state.copy(audioLevel = level)
                    }
                }
            }
        }
        return true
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
        val rms = sqrt(sumSq / samples).toFloat()
        return (rms * 2.6f).coerceIn(0f, 1f)
    }

    private fun startNearbyAdvertising(deviceName: String) {
        val options = AdvertisingOptions.Builder()
            .setStrategy(Strategy.P2P_STAR)
            .build()

        connectionsClient.startAdvertising(
            deviceName,
            EchoProtocol.SERVICE_ID,
            connectionLifecycleCallback,
            options
        ).addOnFailureListener { e ->
            EchoStateHolder.updateUi {
                it.copy(errorMessage = "تعذر تفعيل البث القريب: ${ltr(e.localizedMessage ?: "Nearby Error")}")
            }
        }
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, connectionInfo: ConnectionInfo) {
            pendingNames[endpointId] = connectionInfo.endpointName
            connectionsClient.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            val peerName = pendingNames.remove(endpointId) ?: "جهاز مستمع"
            if (result.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                attachClientStream(endpointId, peerName)
            }
        }

        override fun onDisconnected(endpointId: String) {
            pendingNames.remove(endpointId)
            removeClient(endpointId)
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type == Payload.Type.BYTES) {
                val msg = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
                if (msg.startsWith(EchoProtocol.PREFIX_PONG)) {
                    val sentAt = msg.removePrefix(EchoProtocol.PREFIX_PONG).toLongOrNull() ?: return
                    val rtt = (System.currentTimeMillis() - sentAt).coerceIn(1L, 999L).toInt()
                    EchoStateHolder.updateUi { it.copy(latencyMs = rtt / 2) }
                }
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private fun attachClientStream(endpointId: String, peerName: String) {
        serviceScope.launch {
            try {
                connectionsClient.sendPayload(
                    endpointId,
                    Payload.fromBytes(EchoProtocol.buildConfig(activeQuality))
                )
                delay(80)

                val pipe = ParcelFileDescriptor.createPipe()
                val readFd = pipe[0]
                val writeFd = pipe[1]
                val outStream = ParcelFileDescriptor.AutoCloseOutputStream(writeFd)

                val client = ListenerClient(
                    endpointId = endpointId,
                    name = peerName,
                    writeFd = writeFd,
                    outputStream = outStream
                )
                clients[endpointId]?.closeQuietly()
                clients[endpointId] = client

                connectionsClient.sendPayload(endpointId, Payload.fromStream(readFd))
                publishPeerList()
            } catch (_: Exception) {
                removeClient(endpointId)
            }
        }
    }

    private fun disconnectClient(endpointId: String) {
        runCatching {
            connectionsClient.sendPayload(endpointId, Payload.fromBytes(EchoProtocol.buildStop()))
            connectionsClient.disconnectFromEndpoint(endpointId)
        }
        removeClient(endpointId)
    }

    private fun removeClient(endpointId: String) {
        clients.remove(endpointId)?.closeQuietly()
        publishPeerList()
    }

    private fun publishPeerList() {
        val peerList = clients.values.map {
            PeerDevice(endpointId = it.endpointId, name = it.name, isConnected = true)
        }
        EchoStateHolder.updateUi { state ->
            state.copy(
                connectedPeers = peerList,
                latencyMs = if (peerList.isEmpty()) null else state.latencyMs,
                detailText = if (peerList.isEmpty()) {
                    "في انتظار اتصال صديقك من وضع «استماع» — بدون نت"
                } else {
                    "يستمع إليك الآن ${ltr(peerList.size.toString())} جهاز عبر اتصال مباشر"
                }
            )
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = serviceScope.launch {
            while (isActive) {
                delay(2500)
                val firstClient = clients.keys.firstOrNull()
                if (firstClient != null) {
                    runCatching {
                        connectionsClient.sendPayload(
                            firstClient,
                            Payload.fromBytes(EchoProtocol.buildPing(System.currentTimeMillis()))
                        )
                    }
                }
            }
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EchoLink::HostWakeLock").apply {
                acquire(4 * 60 * 60 * 1000L)
            }
        }
    }

    private fun stopHostAndSelf(errorMsg: String?) {
        EchoStateHolder.onDisconnectPeerRequested = null
        captureJob?.cancel()
        pingJob?.cancel()

        for (endpointId in clients.keys.toList()) {
            runCatching {
                connectionsClient.sendPayload(endpointId, Payload.fromBytes(EchoProtocol.buildStop()))
            }
            clients.remove(endpointId)?.closeQuietly()
        }

        runCatching { connectionsClient.stopAdvertising() }
        runCatching { connectionsClient.stopAllEndpoints() }

        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null

        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null

        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null

        EchoStateHolder.resetToIdle()
        if (!errorMsg.isNullOrBlank()) {
            EchoStateHolder.updateUi { it.copy(errorMessage = errorMsg) }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

package com.mohamedtarek.echolink.state

import android.content.Context
import android.os.Build
import com.mohamedtarek.echolink.model.AudioQuality
import com.mohamedtarek.echolink.model.EchoMode
import com.mohamedtarek.echolink.model.EchoSettings
import com.mohamedtarek.echolink.model.EchoUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object EchoStateHolder {
    private const val PREFS_NAME = "echolink_prefs_v2"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_QUALITY = "audio_quality"
    private const val KEY_ADPCM = "use_adpcm"
    private const val KEY_MAX_BUFFER_MS = "max_buffer_ms"
    private const val KEY_VOLUME_BOOST = "volume_boost"
    private const val KEY_WAKE_LOCK = "keep_cpu_awake"

    private val _uiState = MutableStateFlow(EchoUiState())
    val uiState: StateFlow<EchoUiState> = _uiState.asStateFlow()

    private val _settings = MutableStateFlow(EchoSettings())
    val settings: StateFlow<EchoSettings> = _settings.asStateFlow()

    @Volatile
    var onDisconnectPeerRequested: ((String) -> Unit)? = null

    @Volatile
    var onConnectToHostRequested: ((String, String) -> Unit)? = null

    @Volatile
    var onResyncRequested: (() -> Unit)? = null

    @Volatile
    var onToggleMuteRequested: (() -> Unit)? = null

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val model = Build.MODEL?.trim().orEmpty()
        val defaultName = if (model.isNotEmpty()) model else "Samsung Galaxy"
        val loaded = EchoSettings(
            deviceName = prefs.getString(KEY_DEVICE_NAME, defaultName) ?: defaultName,
            quality = AudioQuality.fromId(prefs.getString(KEY_QUALITY, AudioQuality.BALANCED.id)),
            useAdpcmCompression = prefs.getBoolean(KEY_ADPCM, true),
            maxBufferMs = prefs.getInt(KEY_MAX_BUFFER_MS, 80).coerceIn(40, 220),
            volumeBoostPercent = prefs.getInt(KEY_VOLUME_BOOST, 100).coerceIn(50, 200),
            keepCpuAwake = prefs.getBoolean(KEY_WAKE_LOCK, true)
        )
        _settings.value = loaded
    }

    fun updateSettings(context: Context, transform: (EchoSettings) -> EchoSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DEVICE_NAME, updated.deviceName.trim().ifEmpty { Build.MODEL ?: "Android" })
            .putString(KEY_QUALITY, updated.quality.id)
            .putBoolean(KEY_ADPCM, updated.useAdpcmCompression)
            .putInt(KEY_MAX_BUFFER_MS, updated.maxBufferMs)
            .putInt(KEY_VOLUME_BOOST, updated.volumeBoostPercent)
            .putBoolean(KEY_WAKE_LOCK, updated.keepCpuAwake)
            .apply()
    }

    fun updateUi(transform: (EchoUiState) -> EchoUiState) {
        _uiState.update(transform)
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun resetToIdle() {
        _uiState.value = EchoUiState(
            mode = EchoMode.IDLE,
            statusText = "جاهز للاتصال الأوفلاين",
            detailText = "اختر وضع البث أو الاستماع لربط الجهازين بدون إنترنت"
        )
    }
}

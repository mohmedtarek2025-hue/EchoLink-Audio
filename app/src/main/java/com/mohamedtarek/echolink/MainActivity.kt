package com.mohamedtarek.echolink

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mohamedtarek.echolink.service.HostBroadcastService
import com.mohamedtarek.echolink.service.ListenerPlaybackService
import com.mohamedtarek.echolink.state.EchoStateHolder
import com.mohamedtarek.echolink.ui.EchoMainScreen
import com.mohamedtarek.echolink.ui.theme.EchoLinkTheme
import com.mohamedtarek.echolink.util.PermissionHelper

class MainActivity : ComponentActivity() {

    private var pendingHostAfterPermissions = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Check only mandatory permissions; optional POST_NOTIFICATIONS won't block audio streaming
        if (!PermissionHelper.hasAllMandatoryPermissions(this, forHost = pendingHostAfterPermissions)) {
            EchoStateHolder.updateUi {
                it.copy(errorMessage = "يرجى قبول أذونات البلوتوث والأجهزة القريبة والصوت ليعمل التطبيق بدون إنترنت")
            }
            return@registerForActivityResult
        }
        if (pendingHostAfterPermissions) {
            launchMediaProjectionConsent()
        } else {
            startListenerService()
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val startIntent = Intent(this, HostBroadcastService::class.java).apply {
                action = HostBroadcastService.ACTION_START
                putExtra(HostBroadcastService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(HostBroadcastService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, startIntent)
        } else {
            EchoStateHolder.updateUi {
                it.copy(errorMessage = "يجب الموافقة على نافذة التقاط الصوت ليتمكن التطبيق من بث صوت التطبيقات")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EchoStateHolder.init(this)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )

        setContent {
            EchoLinkTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val uiState by EchoStateHolder.uiState.collectAsStateWithLifecycle()
                    val settings by EchoStateHolder.settings.collectAsStateWithLifecycle()

                    EchoMainScreen(
                        uiState = uiState,
                        settings = settings,
                        onStartHost = { requestStartHost() },
                        onStopHost = { stopHostService() },
                        onStartListener = { requestStartListener() },
                        onStopListener = { stopListenerService() },
                        onConnectHost = { peer ->
                            EchoStateHolder.onConnectToHostRequested?.invoke(peer.endpointId, peer.name)
                        },
                        onDisconnectPeer = { endpointId ->
                            EchoStateHolder.onDisconnectPeerRequested?.invoke(endpointId)
                        },
                        onToggleMute = {
                            EchoStateHolder.onToggleMuteRequested?.invoke()
                        },
                        onResync = {
                            EchoStateHolder.onResyncRequested?.invoke()
                        },
                        onVolumeBoostChange = { percent ->
                            EchoStateHolder.updateSettings(this) { prev ->
                                prev.copy(volumeBoostPercent = percent)
                            }
                        },
                        onUpdateSettings = { transform ->
                            EchoStateHolder.updateSettings(this, transform)
                        },
                        onDismissError = {
                            EchoStateHolder.clearError()
                        }
                    )
                }
            }
        }
    }

    private fun requestStartHost() {
        EchoStateHolder.clearError()
        pendingHostAfterPermissions = true
        val missing = PermissionHelper.missingRequestablePermissions(this, forHost = true)
        if (missing.isEmpty() || PermissionHelper.hasAllMandatoryPermissions(this, forHost = true)) {
            if (missing.isNotEmpty()) {
                permissionLauncher.launch(missing)
            } else {
                launchMediaProjectionConsent()
            }
        } else {
            permissionLauncher.launch(missing)
        }
    }

    private fun requestStartListener() {
        EchoStateHolder.clearError()
        pendingHostAfterPermissions = false
        val missing = PermissionHelper.missingRequestablePermissions(this, forHost = false)
        if (missing.isEmpty()) {
            startListenerService()
        } else {
            permissionLauncher.launch(missing)
        }
    }

    private fun launchMediaProjectionConsent() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        mediaProjectionLauncher.launch(intent)
    }

    private fun stopHostService() {
        val intent = Intent(this, HostBroadcastService::class.java).apply {
            action = HostBroadcastService.ACTION_STOP
        }
        startService(intent)
    }

    private fun startListenerService() {
        val intent = Intent(this, ListenerPlaybackService::class.java).apply {
            action = ListenerPlaybackService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopListenerService() {
        val intent = Intent(this, ListenerPlaybackService::class.java).apply {
            action = ListenerPlaybackService.ACTION_STOP
        }
        startService(intent)
    }
}

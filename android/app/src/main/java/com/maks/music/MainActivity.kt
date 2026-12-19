package com.maks.music

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.maks.music.ui.MaksScreen
import com.maks.music.ui.MaksTheme
import com.maks.music.ui.MaksViewModel
import com.maks.music.voice.VoiceForegroundService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MaksViewModel by viewModels()

    private var hasAudioPermission by mutableStateOf(false)
    private var askedAudioOnce = false
    private var pendingPushToTalk = false
    private var pendingStartVoiceService = false

    private val initialPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val audioPerm = audioPermissionName()
        val grantedNow = hasPermission(audioPerm) || results[audioPerm] == true
        hasAudioPermission = grantedNow
        if (grantedNow) {
            viewModel.refreshLibrary(forceRescan = true)
        }
        consumePendingVoiceActions()
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted || hasPermission(audioPermissionName())
        if (hasAudioPermission) {
            viewModel.refreshLibrary(forceRescan = true)
        }
    }

    private val voicePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        consumePendingVoiceActions()
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.addMusicFolder(treeUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        hasAudioPermission = hasPermission(audioPermissionName())

        lifecycleScope.launch {
            (application as MaksApplication).exitAppEvents.collect {
                finishAndRemoveTask()
            }
        }

        setContent {
            MaksTheme {
                MaksScreen(
                    viewModel = viewModel,
                    hasAudioPermission = hasAudioPermission,
                    onRequestAudioPermission = { requestAudioPermissionOrOpenSettings() },
                    onPickMusicFolder = { openMusicFolderPicker() },
                    onPushToTalk = { triggerPushToTalkWithPermission() },
                    onToggleAlwaysListening = { enabled -> toggleVoiceService(enabled) },
                    onShutdownApp = {
                        viewModel.shutdownApp()
                    },
                )
            }
        }

        window.decorView.post {
            requestInitialPermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        (application as? MaksApplication)?.bluetoothAutoResume?.start()
        val nowGranted = hasPermission(audioPermissionName())
        val changedToGranted = nowGranted && !hasAudioPermission
        hasAudioPermission = nowGranted
        if (changedToGranted) {
            viewModel.refreshLibrary()
        } else {
            viewModel.ensureLibraryLoadedOnResume()
        }
    }

    override fun onStop() {
        viewModel.savePlaybackSession()
        super.onStop()
    }

    private fun consumePendingVoiceActions() {
        val canRecord = hasPermission(Manifest.permission.RECORD_AUDIO)
        if (pendingPushToTalk) {
            pendingPushToTalk = false
            if (canRecord) {
                viewModel.triggerPushToTalk()
            }
        }
        if (pendingStartVoiceService) {
            pendingStartVoiceService = false
            if (canRecord) {
                startOrStopVoiceService(enable = true)
            }
        }
    }

    private fun requestInitialPermissions() {
        val needed = mutableListOf<String>()
        val audioPerm = audioPermissionName()
        if (!hasPermission(audioPerm)) {
            needed += audioPerm
            askedAudioOnce = true
        }
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
        ) {
            needed += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }

        if (needed.isNotEmpty()) {
            runCatching { initialPermissionsLauncher.launch(needed.toTypedArray()) }
        }
    }

    private fun requestAudioPermissionOrOpenSettings() {
        val audioPerm = audioPermissionName()
        if (hasPermission(audioPerm)) {
            hasAudioPermission = true
            viewModel.refreshLibrary()
            return
        }

        val canShowDialog = !askedAudioOnce || ActivityCompat.shouldShowRequestPermissionRationale(this, audioPerm)
        if (canShowDialog) {
            askedAudioOnce = true
            runCatching { audioPermissionLauncher.launch(audioPerm) }
        } else {
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            )
            startActivity(intent)
        }
    }

    private fun openMusicFolderPicker() {
        runCatching {
            folderPickerLauncher.launch(null)
        }
    }

    private fun missingVoicePermissions(): List<String> {
        val missing = mutableListOf<String>()
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            missing += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
        ) {
            missing += Manifest.permission.BLUETOOTH_CONNECT
        }
        return missing
    }

    private fun triggerPushToTalkWithPermission() {
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            viewModel.triggerPushToTalk()
            return
        }
        val missing = missingVoicePermissions()
        pendingPushToTalk = true
        if (missing.isNotEmpty()) {
            runCatching { voicePermissionsLauncher.launch(missing.toTypedArray()) }
        } else {
            pendingPushToTalk = false
            viewModel.triggerPushToTalk()
        }
    }

    private fun toggleVoiceService(enable: Boolean) {
        if (!enable) {
            pendingStartVoiceService = false
            startOrStopVoiceService(enable = false)
            return
        }
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            startOrStopVoiceService(enable = true)
            return
        }
        val missing = missingVoicePermissions()
        pendingStartVoiceService = true
        if (missing.isNotEmpty()) {
            runCatching { voicePermissionsLauncher.launch(missing.toTypedArray()) }
        } else {
            pendingStartVoiceService = false
            startOrStopVoiceService(enable = true)
        }
    }

    private fun startOrStopVoiceService(enable: Boolean) {
        val intent = Intent(this, VoiceForegroundService::class.java).apply {
            action = if (enable) VoiceForegroundService.ACTION_START else VoiceForegroundService.ACTION_STOP
        }
        runCatching {
            if (enable) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        }
    }

    private fun audioPermissionName(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}
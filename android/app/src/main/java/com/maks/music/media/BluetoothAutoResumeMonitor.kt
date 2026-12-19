package com.maks.music.media

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.maks.music.MaksApplication

/**
 * Надёжный монитор подключения Bluetooth-аудиоустройств (наушники, колонки, автомагнитола).
 * Комбинирует AudioDeviceCallback и системные broadcast-события профилей A2DP / Headset / LE Audio.
 * Игнорирует уже подключенные устройства при запуске приложения, чтобы музыка не стартовала неожиданно.
 */
class BluetoothAutoResumeMonitor(
    context: Context,
    private val isEnabled: () -> Boolean,
    private val isPlaying: () -> Boolean,
    private val onShouldResume: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val connectedBtIds = HashSet<Int>()

    private var registered = false
    private var receiverRegistered = false
    private var startedAtElapsedMs = 0L
    private var lastAutoResumeElapsedMs = 0L
    private var pendingResumeRunnable: Runnable? = null

    private val profileReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val action = intent.action ?: return
            if (action !in SUPPORTED_BT_ACTIONS) return
            val newState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
            val prevState = intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1)
            if (newState != BluetoothProfile.STATE_CONNECTED || prevState == BluetoothProfile.STATE_CONNECTED) return

            val elapsed = SystemClock.elapsedRealtime()
            if (elapsed - startedAtElapsedMs < STARTUP_GRACE_MS) return
            if (!isEnabled()) return
            if (isPlaying()) return
            if (isInVoiceCall()) return
            if (elapsed - lastAutoResumeElapsedMs < DEBOUNCE_MS) return

            scheduleDelayedResume(requireTrackedDevice = false)
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val newlyAdded = addedDevices.filter { isBluetoothOutput(it) && connectedBtIds.add(it.id) }
            if (newlyAdded.isEmpty()) return

            // Пропускаем стартовый снимок AudioDeviceCallback сразу после регистрации
            val elapsed = SystemClock.elapsedRealtime()
            if (elapsed - startedAtElapsedMs < STARTUP_GRACE_MS) return
            if (!isEnabled()) return
            if (isPlaying()) return
            if (isInVoiceCall()) return
            if (elapsed - lastAutoResumeElapsedMs < DEBOUNCE_MS) return

            scheduleDelayedResume(requireTrackedDevice = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            var anyRemoved = false
            for (d in removedDevices) {
                if (connectedBtIds.remove(d.id)) {
                    anyRemoved = true
                }
            }
            if (anyRemoved && connectedBtIds.isEmpty() && !hasConnectedBluetoothOutput()) {
                cancelPendingResume()
            }
        }
    }

    fun start() {
        val am = audioManager ?: return
        if (registered) return
        startedAtElapsedMs = SystemClock.elapsedRealtime()
        connectedBtIds.clear()
        runCatching {
            val existing = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            for (d in existing) {
                if (isBluetoothOutput(d)) {
                    connectedBtIds.add(d.id)
                }
            }
            am.registerAudioDeviceCallback(deviceCallback, mainHandler)
            registered = true
        }
        if (!receiverRegistered) {
            runCatching {
                val filter = IntentFilter().apply {
                    SUPPORTED_BT_ACTIONS.forEach { addAction(it) }
                }
                ContextCompat.registerReceiver(
                    appContext,
                    profileReceiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                receiverRegistered = true
            }
        }
    }

    fun stop() {
        cancelPendingResume()
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { appContext.unregisterReceiver(profileReceiver) }
        }
        if (!registered) return
        registered = false
        runCatching {
            audioManager?.unregisterAudioDeviceCallback(deviceCallback)
        }
        connectedBtIds.clear()
    }

    fun notifyManualResumeTriggered() {
        lastAutoResumeElapsedMs = SystemClock.elapsedRealtime()
        cancelPendingResume()
    }

    private fun scheduleDelayedResume(requireTrackedDevice: Boolean) {
        cancelPendingResume()
        val task = Runnable {
            pendingResumeRunnable = null
            if (!registered) return@Runnable
            if (!isEnabled()) return@Runnable
            if (isPlaying()) return@Runnable
            if (isInVoiceCall()) return@Runnable
            val hasBtRoute = connectedBtIds.isNotEmpty() || hasConnectedBluetoothOutput()
            if (requireTrackedDevice && !hasBtRoute) return@Runnable
            val now = SystemClock.elapsedRealtime()
            if (now - lastAutoResumeElapsedMs < DEBOUNCE_MS) return@Runnable
            lastAutoResumeElapsedMs = now
            runCatching { onShouldResume() }
        }
        pendingResumeRunnable = task
        // Даём Android 700 мс на переключение аудиомаршрута на Bluetooth, чтобы звук не пошёл в динамик телефона
        mainHandler.postDelayed(task, ROUTE_SETTLE_DELAY_MS)
    }

    private fun cancelPendingResume() {
        pendingResumeRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingResumeRunnable = null
    }

    private fun hasConnectedBluetoothOutput(): Boolean {
        val am = audioManager ?: return false
        return runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isBluetoothOutput(it) }
        }.getOrDefault(false)
    }

    private fun isInVoiceCall(): Boolean {
        val mode = runCatching { audioManager?.mode }.getOrNull() ?: AudioManager.MODE_NORMAL
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
    }

    private fun isBluetoothOutput(info: AudioDeviceInfo): Boolean {
        if (!info.isSink) return false
        return when (info.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> true
            AudioDeviceInfo.TYPE_HEARING_AID -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            else -> false
        }
    }

    companion object {
        private const val STARTUP_GRACE_MS = 1_500L
        private const val ROUTE_SETTLE_DELAY_MS = 700L
        private const val DEBOUNCE_MS = 3_000L
        const val ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED =
            "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED"

        val SUPPORTED_BT_ACTIONS = setOf(
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED,
        )
    }
}

/**
 * Системный BroadcastReceiver для подключения Bluetooth-аудио (когда приложение в кэше или перезапущено системой).
 * Не читает имя устройства, поэтому не падает без runtime-разрешения BLUETOOTH_CONNECT.
 */
class BluetoothResumeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in BluetoothAutoResumeMonitor.SUPPORTED_BT_ACTIONS) return
        val newState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
        val prevState = intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1)
        if (newState != BluetoothProfile.STATE_CONNECTED || prevState == BluetoothProfile.STATE_CONNECTED) return

        val app = context.applicationContext as? MaksApplication ?: return
        if (!app.settingsStore.state.value.resumeOnBluetooth) return
        if (app.musicController.uiState.value.isPlaying) return
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mode = runCatching { am?.mode }.getOrNull() ?: AudioManager.MODE_NORMAL
        if (mode != AudioManager.MODE_NORMAL) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastBroadcastResumeMs < 3_000L) return
        lastBroadcastResumeMs = now
        app.bluetoothAutoResume?.notifyManualResumeTriggered()

        val pendingResult = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                if (app.settingsStore.state.value.resumeOnBluetooth &&
                    !app.musicController.uiState.value.isPlaying
                ) {
                    app.musicController.runAfterSessionRestore {
                        try {
                            if (app.settingsStore.state.value.resumeOnBluetooth &&
                                !app.musicController.uiState.value.isPlaying
                            ) {
                                app.musicController.resume()
                            }
                        } finally {
                            runCatching { pendingResult.finish() }
                        }
                    }
                } else {
                    runCatching { pendingResult.finish() }
                }
            } catch (_: Throwable) {
                runCatching { pendingResult.finish() }
            }
        }, 700L)
    }

    companion object {
        @Volatile
        private var lastBroadcastResumeMs: Long = 0L
    }
}

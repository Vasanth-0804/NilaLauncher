package com.nila.launcher.control

import android.app.Activity
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import com.nila.launcher.core.AppRepo
import com.nila.launcher.core.barInsets
import com.nila.launcher.core.blurBehind
import com.nila.launcher.core.dp
import com.nila.launcher.core.dpf
import com.nila.launcher.core.goEdgeToEdge
import com.nila.launcher.core.startSafely
import com.nila.launcher.core.toast
import com.nila.launcher.island.MediaHelper
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** iOS-style Control Center. Opened from Home (top-right swipe) or from any app via the Island service. */
class ControlCenterActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var panel: CcPanel
    private val handler = Handler(Looper.getMainLooper())
    private var closing = false
    private var askedWrite = false

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private val cameraManager by lazy { getSystemService(CameraManager::class.java) }
    private val wifi by lazy { applicationContext.getSystemService(WifiManager::class.java) }

    private var torchId: String? = null
    private var torchOn = false
    private var lastVolumeStep = -1

    private val poll = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchId) {
                torchOn = enabled
                panel.torch.active = enabled
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        panel = CcPanel(this)
        root.addView(panel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
        goEdgeToEdge(lightBars = false)
        val blurred = blurBehind(36)
        root.setBackgroundColor(if (blurred) 0x59000000 else 0xF0161618.toInt())

        root.setOnApplyWindowInsetsListener { _, insets ->
            panel.topOffset = insets.barInsets()[1] + dp(52)
            insets
        }

        torchId = findTorch()
        wireActions()
        refresh()

        root.alpha = 0f
        root.animate().alpha(1f).setDuration(180).start()
        panel.translationY = -dpf(40)
        panel.scaleX = 0.96f
        panel.scaleY = 0.96f
        panel.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(280)
            .setInterpolator(DecelerateInterpolator(1.8f)).start()
    }

    override fun onResume() {
        super.onResume()
        handler.post(poll)
        try {
            cameraManager?.registerTorchCallback(torchCallback, handler)
        } catch (e: Exception) {
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(poll)
        try {
            cameraManager?.unregisterTorchCallback(torchCallback)
        } catch (e: Exception) {
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) finish()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        close()
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    private fun close() {
        if (closing) return
        closing = true
        panel.animate().translationY(-dpf(50)).alpha(0f).setDuration(180).start()
        root.animate().alpha(0f).setDuration(200).withEndAction { finish() }.start()
    }

    /** Opens something full-screen and dismisses Control Center. */
    private fun openAndClose(intent: Intent) {
        if (startSafely(intent)) finish() else toast("Not available on this phone")
    }

    private fun openPanel(intent: Intent, fallback: Intent) {
        if (!startSafely(intent)) openAndClose(fallback)
    }

    private fun canWriteSettings(): Boolean = Settings.System.canWrite(this)

    private fun requestWriteSettings() {
        if (askedWrite) return
        askedWrite = true
        toast("Allow “Modify system settings” for Nila")
        openAndClose(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun wireActions() {
        panel.onClose = { close() }

        panel.conn.onTapIndex = { i ->
            when (i) {
                0 -> openAndClose(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
                1 -> if (Build.VERSION.SDK_INT >= 29) {
                    openPanel(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY), Intent(Settings.ACTION_WIRELESS_SETTINGS))
                } else openAndClose(Intent(Settings.ACTION_WIRELESS_SETTINGS))

                2 -> if (Build.VERSION.SDK_INT >= 29) {
                    openPanel(Intent(Settings.Panel.ACTION_WIFI), Intent(Settings.ACTION_WIFI_SETTINGS))
                } else openAndClose(Intent(Settings.ACTION_WIFI_SETTINGS))

                else -> openAndClose(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        panel.conn.onLongIndex = { i ->
            when (i) {
                0 -> openAndClose(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
                1 -> openAndClose(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                2 -> openAndClose(Intent(Settings.ACTION_WIFI_SETTINGS))
                else -> openAndClose(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }

        // Media
        panel.media.onPlayPause = {
            val c = MediaHelper.controller(this)
            if (c != null) {
                if (MediaHelper.isPlaying(c)) c.transportControls.pause() else c.transportControls.play()
            } else MediaHelper.mediaKey(this, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            handler.postDelayed({ refreshMedia() }, 300)
        }
        panel.media.onNext = {
            val c = MediaHelper.controller(this)
            if (c != null) c.transportControls.skipToNext() else MediaHelper.mediaKey(this, KeyEvent.KEYCODE_MEDIA_NEXT)
            handler.postDelayed({ refreshMedia() }, 400)
        }
        panel.media.onPrev = {
            val c = MediaHelper.controller(this)
            if (c != null) c.transportControls.skipToPrevious() else MediaHelper.mediaKey(this, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            handler.postDelayed({ refreshMedia() }, 400)
        }
        panel.media.onOpen = {
            val c = MediaHelper.controller(this)
            val pi = c?.sessionActivity
            if (pi != null) {
                try {
                    pi.send()
                    finish()
                } catch (e: Exception) {
                }
            } else if (c != null) {
                packageManager.getLaunchIntentForPackage(c.packageName)?.let { openAndClose(it) }
            }
        }

        // Rotation lock
        panel.rotation.onTap = {
            if (canWriteSettings()) {
                val locked = Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0
                Settings.System.putInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (locked) 1 else 0)
                refresh()
            } else requestWriteSettings()
        }

        // Screen mirroring
        panel.cast.onTap = {
            openPanel(Intent(Settings.ACTION_CAST_SETTINGS), Intent(Settings.ACTION_DISPLAY_SETTINGS))
        }

        // Focus / Do Not Disturb
        panel.focus.onTap = {
            val manager = nm
            if (manager != null && manager.isNotificationPolicyAccessGranted) {
                val on = manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                manager.setInterruptionFilter(
                    if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY
                )
                refresh()
            } else {
                toast("Allow Do Not Disturb access for Nila")
                openAndClose(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
        }
        panel.focus.onLong = { openAndClose(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)) }

        // Brightness
        panel.brightness.onStart = {
            if (canWriteSettings()) true else {
                requestWriteSettings()
                false
            }
        }
        panel.brightness.onChange = { pos -> setBrightness(pos) }

        // Volume
        panel.volume.onChange = { pos ->
            val am = audio
            if (am != null) {
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val step = (pos * maxVol).roundToInt()
                if (step != lastVolumeStep) {
                    lastVolumeStep = step
                    try {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
                        panel.volume.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } catch (e: SecurityException) {
                    }
                }
            }
        }

        // Bottom row
        panel.torch.onTap = { toggleTorch() }
        panel.timer.onTap = {
            if (!startSafely(Intent(AlarmClock.ACTION_SHOW_TIMERS))) openAndClose(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            else finish()
        }
        panel.calc.onTap = {
            val sel = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            if (startSafely(sel)) finish() else {
                val app = AppRepo.apps.firstOrNull { it.packageName.contains("calc") }
                if (app != null) {
                    AppRepo.launch(this, app, null)
                    finish()
                } else toast("No calculator app found")
            }
        }
        panel.camera.onTap = { openAndClose(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
    }

    private fun setBrightness(pos: Float) {
        val v = (pos * pos * 255f).roundToInt().coerceIn(1, 255)
        val lp = window.attributes
        lp.screenBrightness = max(pos * pos, 0.01f)
        window.attributes = lp
        try {
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, v)
        } catch (e: Exception) {
        }
    }

    private fun findTorch(): String? {
        val cm = cameraManager ?: return null
        return try {
            cm.cameraIdList.firstOrNull { id ->
                val ch = cm.getCameraCharacteristics(id)
                ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun toggleTorch() {
        val id = torchId
        val cm = cameraManager
        if (id == null || cm == null) {
            toast("Flashlight not available")
            return
        }
        try {
            cm.setTorchMode(id, !torchOn)
        } catch (e: CameraAccessException) {
            toast("Camera is in use")
        } catch (e: Exception) {
        }
    }

    private fun isMobileDataOn(): Boolean {
        try {
            val tm = getSystemService(TelephonyManager::class.java)
            if (tm != null) return tm.isDataEnabled
        } catch (e: Exception) {
        }
        return try {
            val cm = getSystemService(ConnectivityManager::class.java)
            cm?.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        } catch (e: Exception) {
            false
        }
    }

    private fun isBluetoothOn(): Boolean = try {
        getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    } catch (e: Exception) {
        false
    }

    private fun refresh() {
        val cr = contentResolver
        val c = panel.conn
        c.states[0] = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        c.states[1] = isMobileDataOn()
        c.states[2] = try {
            wifi?.isWifiEnabled == true
        } catch (e: Exception) {
            false
        }
        c.states[3] = isBluetoothOn()
        c.invalidate()

        panel.rotation.active = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 1) == 0
        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        panel.focus.active = filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        panel.torch.active = torchOn

        val am = audio
        if (am != null && !panel.volume.tracking) {
            panel.volume.value = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        }
        if (!panel.brightness.tracking) {
            val b = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
            panel.brightness.value = sqrt(b.coerceIn(0, 255) / 255f)
        }
        refreshMedia()
    }

    private fun refreshMedia() {
        val ctrl = MediaHelper.controller(this)
        if (ctrl == null) {
            panel.media.update("Not Playing", "", false, null)
            return
        }
        val md = ctrl.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: "Not Playing"
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val art = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        panel.media.update(title, artist, MediaHelper.isPlaying(ctrl), art)
    }
}

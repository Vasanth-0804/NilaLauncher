package com.nila.launcher.island

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.nila.launcher.control.ControlCenterActivity
import com.nila.launcher.core.Prefs
import com.nila.launcher.core.dp
import kotlin.math.max

/**
 * Accessibility service used only to draw on top of every app (including over the status bar):
 *  - the Dynamic Island pill around the front camera
 *  - an invisible strip in the top-right corner: swipe down there to open Control Center.
 * It does not read screen content (canRetrieveWindowContent = false).
 */
class IslandService : AccessibilityService(), IslandHub.Listener, IslandView.Host {

    private var wm: WindowManager? = null
    private var island: IslandView? = null
    private var islandLp: WindowManager.LayoutParams? = null
    private var handle: View? = null
    private var centerX = 0
    private var landscape = false
    private var fullscreen = false
    private var receiverRegistered = false

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> applySettings() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val v = island ?: return
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> v.showCharging(batteryPct())
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    if (isInitialStickyBroadcast) return
                    v.showRinger(intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, AudioManager.RINGER_MODE_NORMAL))
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefsListener)
        IslandHub.add(this)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(receiver, filter)
        receiverRegistered = true
        applySettings()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        removeIsland()
        removeHandle()
        IslandHub.remove(this)
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        if (receiverRegistered) {
            try {
                unregisterReceiver(receiver)
            } catch (e: Exception) {
            }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        // Screen size / cutout may have changed: rebuild the windows.
        removeIsland()
        removeHandle()
        applySettings()
    }

    private fun applySettings() {
        if (Prefs.get(this, Prefs.CC_HANDLE) && !landscape) ensureHandle() else removeHandle()
        if (Prefs.get(this, Prefs.ISLAND_ENABLED)) ensureIsland() else removeIsland()
        island?.let {
            it.idleVisible = Prefs.get(this, Prefs.ISLAND_IDLE)
            updateSuppressed()
        }
    }

    private fun updateSuppressed() {
        val hideFs = Prefs.get(this, Prefs.ISLAND_HIDE_FULLSCREEN)
        island?.suppressed = landscape || (hideFs && fullscreen)
    }

    // ---------------------------------------------------------------- geometry

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    /** Returns [screenWidth, centerX, top] for the pill, aligned with the punch-hole camera. */
    @Suppress("DEPRECATION")
    private fun geometry(): IntArray {
        val dm = DisplayMetrics()
        val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) display.getRealMetrics(dm) else dm.setTo(resources.displayMetrics)
        val sw = dm.widthPixels
        var cx = sw / 2
        var cy = statusBarHeight() / 2
        if (Build.VERSION.SDK_INT >= 29 && display != null) {
            val rect = display.cutout?.boundingRects?.firstOrNull {
                it.top < dm.heightPixels / 4 && it.width() < sw / 2
            }
            if (rect != null) {
                cx = rect.centerX()
                cy = rect.centerY()
            }
        }
        val top = max(dp(3), cy - dp(14))
        return intArrayOf(sw, cx, top)
    }

    // ---------------------------------------------------------------- island window

    private fun ensureIsland() {
        if (island != null) return
        val w = wm ?: return
        val g = geometry()
        centerX = g[1]
        val v = IslandView(this, this)
        v.screenWidth = g[0]
        val lp = WindowManager.LayoutParams(
            4, 4,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = centerX - 2
        lp.y = g[2]
        lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        lp.title = "NilaIsland"
        v.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                fullscreen = !insets.isVisible(WindowInsets.Type.statusBars())
                updateSuppressed()
            }
            insets
        }
        try {
            w.addView(v, lp)
        } catch (e: Exception) {
            return
        }
        island = v
        islandLp = lp
        v.idleVisible = Prefs.get(this, Prefs.ISLAND_IDLE)
        updateSuppressed()
        v.setMedia(IslandHub.media)
        v.setCall(IslandHub.call)
        v.updateMode()
    }

    private fun removeIsland() {
        val v = island ?: return
        try {
            wm?.removeView(v)
        } catch (e: Exception) {
        }
        island = null
        islandLp = null
    }

    override fun requestWindowSize(w: Int, h: Int) {
        val v = island ?: return
        val lp = islandLp ?: return
        val nw = max(2, w)
        val nh = max(2, h)
        if (lp.width == nw && lp.height == nh) return
        lp.width = nw
        lp.height = nh
        lp.x = centerX - nw / 2
        try {
            wm?.updateViewLayout(v, lp)
        } catch (e: Exception) {
        }
    }

    override fun sendIntent(pi: PendingIntent?) {
        if (pi == null) return
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(this, 0, null, null, null, null, opts.toBundle())
            } else {
                pi.send()
            }
        } catch (e: Exception) {
        }
    }

    override fun openPackage(pkg: String) {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(i)
        } catch (e: Exception) {
        }
    }

    // ---------------------------------------------------------------- Control Center corner

    private fun ensureHandle() {
        if (handle != null) return
        val w = wm ?: return
        val g = geometry()
        val sw = g[0]
        val v = object : View(this) {
            private var downY = 0f
            private var fired = false

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = e.rawY
                        fired = false
                    }

                    MotionEvent.ACTION_MOVE -> if (!fired && e.rawY - downY > dp(14)) {
                        fired = true
                        openControlCenter()
                    }
                }
                return true
            }
        }
        val lp = WindowManager.LayoutParams(
            (sw * 0.3f).toInt(), max(statusBarHeight(), dp(26)),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.END
        lp.x = 0
        lp.y = 0
        lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        lp.title = "NilaControlCenterCorner"
        try {
            w.addView(v, lp)
            handle = v
        } catch (e: Exception) {
        }
    }

    private fun removeHandle() {
        val v = handle ?: return
        try {
            wm?.removeView(v)
        } catch (e: Exception) {
        }
        handle = null
    }

    private fun openControlCenter() {
        val km = getSystemService(KeyguardManager::class.java)
        if (km?.isKeyguardLocked == true) return
        val i = Intent(this, ControlCenterActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try {
            startActivity(i)
        } catch (e: Exception) {
        }
    }

    private fun batteryPct(): Int =
        getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0

    // ---------------------------------------------------------------- IslandHub

    override fun onMediaChanged(m: IslandHub.Media?) {
        island?.setMedia(m)
    }

    override fun onCallChanged(c: IslandHub.Call?) {
        island?.setCall(c)
    }

    override fun onNotification(n: IslandHub.Notif) {
        island?.showNotification(n)
    }
}

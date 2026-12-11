package com.nila.launcher.settings

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nila.launcher.core.Fonts
import com.nila.launcher.core.IosColors
import com.nila.launcher.core.Prefs
import com.nila.launcher.core.barInsets
import com.nila.launcher.core.dp
import com.nila.launcher.core.dpf
import com.nila.launcher.core.goEdgeToEdge
import com.nila.launcher.core.roundRect
import com.nila.launcher.core.startSafely
import com.nila.launcher.core.toast
import com.nila.launcher.island.IslandService
import com.nila.launcher.island.NotifService

/** Setup + preferences, styled like iOS Settings. */
class SettingsActivity : Activity() {

    private lateinit var content: LinearLayout
    private val statusViews = HashMap<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(0xFFF2F2F7.toInt())
        scroll.isVerticalScrollBarEnabled = false
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        scroll.addView(content)
        setContentView(scroll)
        goEdgeToEdge(lightBars = true)
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val b = insets.barInsets()
            content.setPadding(dp(16), b[1] + dp(12), dp(16), b[3] + dp(32))
            insets
        }
        build()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    // ---------------------------------------------------------------- UI building

    private fun build() {
        content.addView(TextView(this).apply {
            text = "Nila Launcher"
            textSize = 32f
            typeface = Fonts.bold
            setTextColor(Color.BLACK)
            setPadding(dp(4), dp(8), 0, dp(14))
        })

        section("SETUP")
        group {
            it.addView(linkRow("default", "Set as Home app") { requestHome() })
            it.addView(divider())
            it.addView(linkRow("access", "Dynamic Island & Control Center") {
                startSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
            it.addView(divider())
            it.addView(linkRow("notif", "Music & calls in the Island") {
                startSafely(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
            it.addView(divider())
            it.addView(linkRow("write", "Brightness & rotation lock") {
                startSafely(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            })
            it.addView(divider())
            it.addView(linkRow("dnd", "Do Not Disturb toggle") {
                startSafely(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            })
        }
        footer(
            "If Android says “Restricted setting” when you turn on Dynamic Island or notification access: " +
                "open Settings › Apps › Nila Launcher, tap ⋮ (top right) › Allow restricted settings, then try again."
        )

        section("DYNAMIC ISLAND")
        group {
            it.addView(switchRow("Show Dynamic Island", Prefs.ISLAND_ENABLED))
            it.addView(divider())
            it.addView(switchRow("Show pill when idle", Prefs.ISLAND_IDLE))
            it.addView(divider())
            it.addView(switchRow("Calls in the Island", Prefs.ISLAND_CALLS))
            it.addView(divider())
            it.addView(switchRow("Notifications in the Island", Prefs.ISLAND_NOTIFS))
            it.addView(divider())
            it.addView(switchRow("Hide in full-screen apps", Prefs.ISLAND_HIDE_FULLSCREEN))
        }
        footer("Music, charging and the silent-mode switch always show in the Island when it is on.")

        section("CONTROL CENTER")
        group {
            it.addView(switchRow("Swipe down from top-right corner", Prefs.CC_HANDLE))
        }
        footer("On the Home Screen you can always swipe down on the right side to open Control Center, and in the middle to search.")

        section("HOME SCREEN")
        group {
            it.addView(switchRow("Add new apps to Home Screen", Prefs.ADD_NEW_APPS))
            it.addView(divider())
            it.addView(switchRow("Show app names", Prefs.SHOW_LABELS))
            it.addView(divider())
            it.addView(linkRow(null, "Reset Home Screen layout", destructive = true) { confirmReset() })
        }
        footer("Touch and hold an app or an empty area to edit the Home Screen. The last page is the App Library.")
    }

    private fun section(title: String) {
        content.addView(TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(0xFF6D6D72.toInt())
            setPadding(dp(16), dp(18), dp(16), dp(6))
        })
    }

    private fun footer(text: String) {
        content.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(0xFF6D6D72.toInt())
            setPadding(dp(16), dp(6), dp(16), dp(4))
        })
    }

    private fun group(fill: (LinearLayout) -> Unit) {
        val g = LinearLayout(this)
        g.orientation = LinearLayout.VERTICAL
        g.background = roundRect(Color.WHITE, dpf(12))
        g.clipToOutline = true
        fill(g)
        content.addView(g, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(0xFFC6C6C8.toInt())
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(16) }
    }

    private fun baseRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(50)
        setPadding(dp(16), dp(8), dp(14), dp(8))
    }

    private fun titleView(text: String, color: Int = Color.BLACK): TextView = TextView(this).apply {
        this.text = text
        textSize = 16.5f
        setTextColor(color)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun linkRow(statusKey: String?, title: String, destructive: Boolean = false, onClick: () -> Unit): View {
        val row = baseRow()
        row.isClickable = true
        row.setOnClickListener { onClick() }
        row.addView(
            titleView(title, if (destructive) IosColors.RED else Color.BLACK),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (statusKey != null) {
            val status = TextView(this).apply {
                textSize = 15f
                setTextColor(0xFF8E8E93.toInt())
            }
            statusViews[statusKey] = status
            row.addView(status)
        }
        if (!destructive) {
            row.addView(TextView(this).apply {
                text = "›"
                textSize = 22f
                setTextColor(0xFFC4C4C7.toInt())
                setPadding(dp(8), 0, 0, dp(2))
            })
        }
        return row
    }

    private fun switchRow(title: String, key: String): View {
        val row = baseRow()
        row.addView(titleView(title), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val sw = IosSwitch(this)
        sw.setChecked(Prefs.get(this, key), animate = false)
        sw.onChange = { Prefs.set(this, key, it) }
        row.addView(sw)
        return row
    }

    // ---------------------------------------------------------------- status

    private fun isDefaultHome(): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val ri = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.packageName == packageName
    }

    private fun isAccessibilityOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, IslandService::class.java)
        return s.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun refreshStatus() {
        fun set(key: String, ok: Boolean) {
            val v = statusViews[key] ?: return
            v.text = if (ok) "On" else "Off"
            v.setTextColor(if (ok) 0xFF34C759.toInt() else 0xFF8E8E93.toInt())
        }
        set("default", isDefaultHome())
        set("access", isAccessibilityOn())
        set("notif", NotifService.isGranted(this))
        set("write", Settings.System.canWrite(this))
        set("dnd", getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true)
    }

    // ---------------------------------------------------------------- actions

    @Suppress("DEPRECATION")
    private fun requestHome() {
        if (isDefaultHome()) {
            toast("Nila is already your Home app")
            return
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                try {
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 41)
                    return
                } catch (e: Exception) {
                }
            }
        }
        if (!startSafely(Intent(Settings.ACTION_HOME_SETTINGS))) startSafely(Intent(Settings.ACTION_SETTINGS))
    }

    private fun confirmReset() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Reset Home Screen?")
            .setMessage("All apps go back to their default places. Your apps are not deleted.")
            .setPositiveButton("Reset") { _, _ ->
                Prefs.set(this, Prefs.RESET_LAYOUT, true)
                toast("Home Screen will reset when you go Home")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

/** iOS-style toggle. */
class IosSwitch(ctx: Context) : View(ctx) {
    var checked = false
        private set
    var onChange: ((Boolean) -> Unit)? = null

    private var pos = 0f
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(ctx.dpf(2.5f), 0f, ctx.dpf(1.5f), 0x33000000)
    }
    private val evaluator = ArgbEvaluator()
    private val r = RectF()

    init {
        isClickable = true
        setOnClickListener {
            setChecked(!checked, animate = true)
            onChange?.invoke(checked)
        }
    }

    fun setChecked(value: Boolean, animate: Boolean) {
        checked = value
        val target = if (value) 1f else 0f
        if (!animate) {
            pos = target
            invalidate()
            return
        }
        ValueAnimator.ofFloat(pos, target).apply {
            duration = 220
            addUpdateListener {
                pos = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(51), dp(31))
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        track.color = evaluator.evaluate(pos, 0xFFE9E9EA.toInt(), 0xFF34C759.toInt()) as Int
        r.set(0f, 0f, width.toFloat(), h)
        c.drawRoundRect(r, h / 2f, h / 2f, track)
        val kr = h / 2f - dpf(2)
        val cx = dpf(2) + kr + pos * (width - 2 * (dpf(2) + kr))
        c.drawCircle(cx, h / 2f, kr, knob)
    }
}

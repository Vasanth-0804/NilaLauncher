package com.nila.launcher.core

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast

fun Context.dpf(v: Number): Float = v.toFloat() * resources.displayMetrics.density
fun Context.dp(v: Number): Int = Math.round(dpf(v))
fun Context.spf(v: Number): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v.toFloat(), resources.displayMetrics)

fun View.dpf(v: Number): Float = context.dpf(v)
fun View.dp(v: Number): Int = context.dp(v)
fun View.spf(v: Number): Float = context.spf(v)

fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

fun roundRect(color: Int, radius: Float): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

fun oval(color: Int): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

object Fonts {
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
}

/** iOS-like system colours. */
object IosColors {
    const val BLUE = 0xFF0A84FF.toInt()
    const val GREEN = 0xFF30D158.toInt()
    const val ORANGE = 0xFFFF9F0A.toInt()
    const val RED = 0xFFFF453A.toInt()
    const val INDIGO = 0xFF5E5CE6.toInt()
    const val GREY = 0xFF8E8E93.toInt()
    const val LIGHT_BLUE = 0xFF007AFF.toInt()
}

/** System bar insets as [left, top, right, bottom]. */
fun WindowInsets.barInsets(): IntArray {
    return if (Build.VERSION.SDK_INT >= 30) {
        val i = getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        intArrayOf(i.left, i.top, i.right, i.bottom)
    } else {
        @Suppress("DEPRECATION")
        intArrayOf(systemWindowInsetLeft, systemWindowInsetTop, systemWindowInsetRight, systemWindowInsetBottom)
    }
}

/** Bottom inset including the on-screen keyboard. */
fun WindowInsets.bottomWithIme(): Int {
    return if (Build.VERSION.SDK_INT >= 30) {
        maxOf(
            getInsets(WindowInsets.Type.ime()).bottom,
            getInsets(WindowInsets.Type.systemBars()).bottom
        )
    } else {
        @Suppress("DEPRECATION")
        systemWindowInsetBottom
    }
}

@Suppress("DEPRECATION")
fun Activity.goEdgeToEdge(lightBars: Boolean) {
    val w = window
    w.statusBarColor = Color.TRANSPARENT
    w.navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= 29) {
        w.isNavigationBarContrastEnforced = false
        w.isStatusBarContrastEnforced = false
    }
    if (Build.VERSION.SDK_INT >= 30) {
        w.setDecorFitsSystemWindows(false)
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        w.insetsController?.setSystemBarsAppearance(if (lightBars) mask else 0, mask)
    } else {
        var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (lightBars) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        w.decorView.systemUiVisibility = flags
    }
}

/**
 * Real frosted glass: blurs whatever is behind this (translucent) window on Android 12+.
 * Returns true when the blur is active, so callers can choose a lighter scrim.
 */
fun Activity.blurBehind(radiusDp: Int): Boolean {
    if (Build.VERSION.SDK_INT < 31) return false
    val wm = getSystemService(WindowManager::class.java) ?: return false
    if (!wm.isCrossWindowBlurEnabled) return false
    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
    val lp = window.attributes
    lp.blurBehindRadius = dp(radiusDp)
    window.attributes = lp
    return true
}

fun Context.startSafely(intent: Intent, options: Bundle? = null): Boolean {
    return try {
        if (this !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent, options)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }
}

fun Context.toast(msg: String) {
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

/** Loads one of our white vector glyphs as an independent (tintable) drawable. */
fun Context.glyph(resId: Int): Drawable = getDrawable(resId)!!.mutate()

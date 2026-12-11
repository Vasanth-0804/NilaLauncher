package com.nila.launcher.home

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewConfiguration
import com.nila.launcher.core.AppInfo
import com.nila.launcher.core.Fonts
import com.nila.launcher.core.IconFactory
import com.nila.launcher.core.dpf
import com.nila.launcher.core.spf
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * One app icon (squircle + label). Handles tap, long-press, jiggle and drag start.
 */
class AppIconView(ctx: Context, app: AppInfo, showLabel: Boolean) : View(ctx) {

    interface Callbacks {
        fun onIconClick(v: AppIconView)

        /** Return true if a drag was started. */
        fun onIconLongPress(v: AppIconView, rawX: Float, rawY: Float): Boolean

        /** Return true if a drag was started. */
        fun onIconDragStart(v: AppIconView, rawX: Float, rawY: Float): Boolean
        fun onIconDragMove(rawX: Float, rawY: Float)
        fun onIconDragEnd(rawX: Float, rawY: Float, cancelled: Boolean)
        fun onIconRemoveClick(v: AppIconView)
        fun isJiggling(): Boolean
    }

    var app: AppInfo = app
        private set
    val key: String get() = app.key
    var callbacks: Callbacks? = null

    var showLabel: Boolean = showLabel
        set(v) {
            if (field != v) {
                field = v
                updateLabel()
                invalidate()
            }
        }

    val iconSize: Int = IconFactory.iconSizePx(ctx)

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pressFilter = PorterDuffColorFilter(0x59000000, PorterDuff.Mode.SRC_ATOP)
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = ctx.spf(11.5f)
        typeface = Fonts.regular
        textAlign = Paint.Align.CENTER
        setShadowLayer(ctx.dpf(3), 0f, ctx.dpf(0.6f), 0x73000000)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2D1D1D6.toInt() }
    private val minusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1C1C1E.toInt()
        strokeWidth = ctx.dpf(2.2f)
        strokeCap = Paint.Cap.ROUND
    }
    private var labelText = ""
    private val iconRect = RectF()

    var jiggling = false
        private set
    private var wobble: ObjectAnimator? = null

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var moved = false
    private var longPressFired = false
    private var dragActive = false

    private val longPress = Runnable {
        longPressFired = true
        if (isPressed) {
            isPressed = false
            invalidate()
        }
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        dragActive = callbacks?.onIconLongPress(this, lastRawX, lastRawY) == true
    }

    fun bind(newApp: AppInfo) {
        app = newApp
        updateLabel()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(iconSize + dpf(16).toInt(), widthMeasureSpec)
        val h = resolveSize(iconSize + dpf(28).toInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateLabel()
    }

    private fun updateLabel() {
        labelText = if (showLabel && width > 0) {
            TextUtils.ellipsize(app.label, labelPaint, width - dpf(4), TextUtils.TruncateAt.END).toString()
        } else ""
    }

    private fun computeIconRect() {
        val left = (width - iconSize) / 2f
        val top = iconTop(height.toFloat(), showLabel, iconSize.toFloat(), resources.displayMetrics.density)
        iconRect.set(left, top, left + iconSize, top + iconSize)
    }

    /** Icon top-left in screen coordinates (used by drag & drop). */
    fun iconScreenPos(out: IntArray) {
        computeIconRect()
        getLocationOnScreen(out)
        out[0] += iconRect.left.toInt()
        out[1] += iconRect.top.toInt()
    }

    override fun onDraw(c: Canvas) {
        computeIconRect()
        iconPaint.colorFilter = if (isPressed) pressFilter else null
        c.drawBitmap(app.icon, null, iconRect, iconPaint)
        if (showLabel && labelText.isNotEmpty()) {
            c.drawText(labelText, width / 2f, iconRect.bottom + dpf(15.5f), labelPaint)
        }
        if (jiggling) {
            val r = dpf(10.5f)
            val cx = iconRect.left + dpf(5)
            val cy = iconRect.top + dpf(5)
            c.drawCircle(cx, cy, r, badgePaint)
            val half = dpf(4.5f)
            c.drawLine(cx - half, cy, cx + half, cy, minusPaint)
        }
    }

    private fun inBadge(x: Float, y: Float): Boolean {
        computeIconRect()
        val cx = iconRect.left + dpf(5)
        val cy = iconRect.top + dpf(5)
        val r = dpf(20)
        return abs(x - cx) < r && abs(y - cy) < r
    }

    // ---------------- jiggle ----------------

    fun setJiggle(on: Boolean) {
        if (jiggling == on) return
        jiggling = on
        if (on) startWobble() else stopWobble()
        invalidate()
    }

    private fun startWobble() {
        wobble?.cancel()
        if (!isAttachedToWindow) return
        val amp = 1.7f
        wobble = ObjectAnimator.ofFloat(this, View.ROTATION, -amp, amp).apply {
            duration = (110 + Random.nextInt(35)).toLong()
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            startDelay = Random.nextLong(0, 120)
            start()
        }
    }

    private fun stopWobble() {
        wobble?.cancel()
        wobble = null
        rotation = 0f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (jiggling) startWobble()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        wobble?.cancel()
        wobble = null
        removeCallbacks(longPress)
    }

    // ---------------- touch ----------------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cb = callbacks ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = e.rawX
                downRawY = e.rawY
                lastRawX = e.rawX
                lastRawY = e.rawY
                moved = false
                longPressFired = false
                dragActive = false
                if (cb.isJiggling()) {
                    // In edit mode a touch on an icon means "move this icon", not "swipe pages".
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else {
                    isPressed = true
                    invalidate()
                }
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                lastRawX = e.rawX
                lastRawY = e.rawY
                if (dragActive) {
                    cb.onIconDragMove(e.rawX, e.rawY)
                    return true
                }
                if (!moved && (abs(e.rawX - downRawX) > slop || abs(e.rawY - downRawY) > slop)) {
                    moved = true
                    removeCallbacks(longPress)
                    if (isPressed) {
                        isPressed = false
                        invalidate()
                    }
                    if (cb.isJiggling() && !longPressFired) {
                        dragActive = cb.onIconDragStart(this, e.rawX, e.rawY)
                        if (dragActive) cb.onIconDragMove(e.rawX, e.rawY)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val wasPressed = isPressed
                if (isPressed) {
                    isPressed = false
                    invalidate()
                }
                if (dragActive) {
                    dragActive = false
                    cb.onIconDragEnd(e.rawX, e.rawY, false)
                    return true
                }
                if (!moved && !longPressFired) {
                    if (cb.isJiggling()) {
                        if (inBadge(e.x, e.y)) cb.onIconRemoveClick(this)
                    } else if (wasPressed) {
                        playSoundEffect(SoundEffectConstants.CLICK)
                        cb.onIconClick(this)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (isPressed) {
                    isPressed = false
                    invalidate()
                }
                if (dragActive) {
                    dragActive = false
                    cb.onIconDragEnd(lastRawX, lastRawY, true)
                }
                return true
            }
        }
        return true
    }

    companion object {
        /** Where the icon sits vertically inside a cell of the given height. */
        fun iconTop(cellHeight: Float, withLabel: Boolean, iconSize: Float, density: Float): Float {
            return if (withLabel) {
                val total = iconSize + 20f * density
                max(2f * density, (cellHeight - total) / 2f - 2f * density)
            } else {
                (cellHeight - iconSize) / 2f
            }
        }
    }
}

/** Plain tap / long-press behaviour for icons outside the editable Home screen. */
open class SimpleIconCallbacks(
    private val onClick: (AppIconView) -> Unit,
    private val onLong: ((AppIconView) -> Unit)? = null
) : AppIconView.Callbacks {
    override fun onIconClick(v: AppIconView) = onClick(v)
    override fun onIconLongPress(v: AppIconView, rawX: Float, rawY: Float): Boolean {
        onLong?.invoke(v)
        return false
    }

    override fun onIconDragStart(v: AppIconView, rawX: Float, rawY: Float): Boolean = false
    override fun onIconDragMove(rawX: Float, rawY: Float) {}
    override fun onIconDragEnd(rawX: Float, rawY: Float, cancelled: Boolean) {}
    override fun onIconRemoveClick(v: AppIconView) {}
    override fun isJiggling(): Boolean = false
}

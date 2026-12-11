package com.nila.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import com.nila.launcher.core.dpf
import kotlin.math.max
import kotlin.math.min

/**
 * A container that lays icons out in slots by their order (iOS-style packed grid).
 * When the order changes, icons glide to their new slots.
 */
abstract class IconContainer(ctx: Context) : ViewGroup(ctx) {
    protected val order = ArrayList<View>()

    /** The icon being dragged: stays attached (so it keeps receiving touches) but is not laid out. */
    var holdView: View? = null

    private var animateNextLayout = false
    private val tmp = Rect()

    open val capacity: Int get() = Int.MAX_VALUE

    val itemCount: Int get() = order.size

    init {
        clipChildren = false
        clipToPadding = false
    }

    fun setOrder(views: List<View>, animate: Boolean) {
        animateNextLayout = animate
        for (i in childCount - 1 downTo 0) {
            val c = getChildAt(i)
            if (c !in views && c !== holdView) removeViewAt(i)
        }
        for (v in views) {
            if (v.parent !== this) {
                (v.parent as? ViewGroup)?.removeView(v)
                addView(v)
            }
        }
        order.clear()
        order.addAll(views)
        requestLayout()
        invalidate()
    }

    abstract fun slotRect(index: Int, count: Int, out: Rect)

    /** Slot index (0..count) for a point in local coordinates; count = real items, no placeholder. */
    abstract fun slotIndexAt(x: Float, y: Float, count: Int): Int

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val count = max(order.size, 1)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val idx = order.indexOf(c)
            slotRect(if (idx >= 0) idx else 0, count, tmp)
            c.measure(
                MeasureSpec.makeMeasureSpec(max(tmp.width(), 0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(max(tmp.height(), 0), MeasureSpec.EXACTLY)
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val count = order.size
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c === holdView && c !in order) continue
            val idx = order.indexOf(c)
            if (idx < 0 || idx >= capacity) {
                c.layout(0, 0, 0, 0)
                continue
            }
            slotRect(idx, count, tmp)
            val oldL = c.left
            val oldT = c.top
            val hadLayout = c.width > 0
            c.layout(tmp.left, tmp.top, tmp.right, tmp.bottom)
            if (animateNextLayout && hadLayout && (oldL != tmp.left || oldT != tmp.top)) {
                c.translationX += (oldL - tmp.left).toFloat()
                c.translationY += (oldT - tmp.top).toFloat()
                c.animate().translationX(0f).translationY(0f)
                    .setDuration(240).setInterpolator(DecelerateInterpolator(1.5f)).start()
            } else if (!animateNextLayout && (oldL != tmp.left || oldT != tmp.top || !hadLayout)) {
                c.animate().cancel()
                c.translationX = 0f
                c.translationY = 0f
            }
        }
        animateNextLayout = false
    }
}

/** One Home Screen page: 4 columns x 6 rows. */
class CellLayout(ctx: Context) : IconContainer(ctx) {
    val cols = 4
    val rows = 6

    override val capacity: Int get() = cols * rows

    private fun cellW() = (measuredWidth - paddingLeft - paddingRight) / cols
    private fun cellH() = (measuredHeight - paddingTop - paddingBottom) / rows

    override fun slotRect(index: Int, count: Int, out: Rect) {
        val cw = cellW()
        val ch = cellH()
        val col = index % cols
        val row = index / cols
        val l = paddingLeft + col * cw
        val t = paddingTop + row * ch
        out.set(l, t, l + cw, t + ch)
    }

    override fun slotIndexAt(x: Float, y: Float, count: Int): Int {
        val cw = cellW()
        val ch = cellH()
        if (cw <= 0 || ch <= 0) return count
        val col = ((x - paddingLeft) / cw).toInt().coerceIn(0, cols - 1)
        val row = ((y - paddingTop) / ch).toInt().coerceIn(0, rows - 1)
        return min(row * cols + col, count)
    }
}

/** The frosted dock at the bottom (max 4 apps, no labels). */
class DockView(ctx: Context) : IconContainer(ctx) {
    val maxItems = 4
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3DFFFFFF }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1FFFFFFF
        style = Paint.Style.STROKE
        strokeWidth = ctx.dpf(0.8f)
    }
    private val bg = RectF()

    init {
        setWillNotDraw(false)
    }

    private fun geometry(n: Int): FloatArray {
        val inner = (measuredWidth - paddingLeft - paddingRight).toFloat()
        val slots = if (n >= 3) n else 4
        val slotW = inner / slots
        val start = paddingLeft + (inner - slotW * n) / 2f
        return floatArrayOf(start, slotW)
    }

    override fun slotRect(index: Int, count: Int, out: Rect) {
        val g = geometry(max(count, 1))
        val l = g[0] + index * g[1]
        out.set(l.toInt(), paddingTop, (l + g[1]).toInt(), measuredHeight - paddingBottom)
    }

    override fun slotIndexAt(x: Float, y: Float, count: Int): Int {
        val g = geometry(count + 1)
        if (g[1] <= 0f) return count
        return ((x - g[0]) / g[1]).toInt().coerceIn(0, count)
    }

    override fun onDraw(c: Canvas) {
        val r = dpf(30)
        bg.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawRoundRect(bg, r, r, bgPaint)
        bg.inset(dpf(0.4f), dpf(0.4f))
        c.drawRoundRect(bg, r, r, strokePaint)
    }
}

package com.nila.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import com.nila.launcher.core.dpf
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** iOS page dots. */
class PageIndicator(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var pageCount = 1
        set(v) {
            field = v
            invalidate()
        }

    var position = 0f
        set(v) {
            field = v
            invalidate()
        }

    override fun onDraw(c: Canvas) {
        if (pageCount <= 0) return
        val r = dpf(3.6f)
        val spacing = dpf(15)
        val total = (pageCount - 1) * spacing
        val start = width / 2f - total / 2f
        val cy = height / 2f
        for (i in 0 until pageCount) {
            val near = 1f - min(1f, abs(position - i))
            val alpha = (0.32f + 0.68f * near) * 255
            paint.color = (alpha.toInt() shl 24) or 0xFFFFFF
            c.drawCircle(start + i * spacing, cy, r, paint)
        }
    }
}

/**
 * Root of the Home screen. Watches for a downward swipe (Search / Control Center)
 * before the pager or icons see it.
 */
class DragLayer(ctx: Context) : FrameLayout(ctx) {
    interface Callback {
        fun swipeDownAllowed(): Boolean
        fun onSwipeDown(startX: Float, startY: Float)
    }

    var callback: Callback? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var swiping = false
    private var fired = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        val cb = callback ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                swiping = false
                fired = false
                tracking = cb.swipeDownAllowed()
            }

            MotionEvent.ACTION_MOVE -> if (tracking && !swiping) {
                val dx = e.x - downX
                val dy = e.y - downY
                if (dy > slop * 1.5f && dy > abs(dx) * 1.3f) {
                    swiping = true
                    return true
                }
                if (abs(dx) > slop * 2 || dy < -slop * 2) tracking = false
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
        }
        return swiping
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!swiping) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (!fired && e.y - downY > dpf(34)) {
                fired = true
                callback?.onSwipeDown(downX, downY)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                swiping = false
                tracking = false
            }
        }
        return true
    }
}

/** Simple N-column grid with fixed cell height. */
class SimpleGrid(ctx: Context, private val cols: Int, private val cellHeight: Int) : ViewGroup(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val cw = (w - paddingLeft - paddingRight) / cols
        val rows = (childCount + cols - 1) / cols
        val ws = MeasureSpec.makeMeasureSpec(max(cw, 0), MeasureSpec.EXACTLY)
        val hs = MeasureSpec.makeMeasureSpec(cellHeight, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(ws, hs)
        setMeasuredDimension(w, paddingTop + paddingBottom + rows * cellHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (r - l - paddingLeft - paddingRight) / cols
        for (i in 0 until childCount) {
            val x = paddingLeft + (i % cols) * cw
            val y = paddingTop + (i / cols) * cellHeight
            getChildAt(i).layout(x, y, x + cw, y + cellHeight)
        }
    }
}

/** ScrollView that wraps its content but never grows taller than [maxHeight]. */
class MaxHeightScrollView(ctx: Context, private val maxH: Int) : ScrollView(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }
}

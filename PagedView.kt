package com.nila.launcher.home

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import com.nila.launcher.core.dpf
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Horizontal pager with iOS-like paging, fling and edge resistance. */
class PagedView(ctx: Context) : ViewGroup(ctx) {

    interface Listener {
        fun onPageScrolled(position: Float)
        fun onPageSettled(page: Int)
        fun onEmptyTap()
        fun onEmptyLongPress()
    }

    var listener: Listener? = null
    var swipeEnabled = true

    var currentPage = 0
        private set

    private val scroller = OverScroller(ctx, DecelerateInterpolator(1.8f))
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val flingMin = ctx.dpf(380)
    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var carry = 0f
    private var dragging = false
    private var movedTap = false

    private val longPress = Runnable {
        if (!dragging && !movedTap) {
            movedTap = true
            listener?.onEmptyLongPress()
        }
    }

    val pageCount: Int get() = childCount

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val ws = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val hs = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(ws, hs)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0 until childCount) getChildAt(i).layout(i * w, 0, (i + 1) * w, h)
        if (currentPage > childCount - 1) currentPage = max(0, childCount - 1)
        if (scroller.isFinished && !dragging) scrollTo(currentPage * w, 0)
    }

    fun setPage(page: Int, animate: Boolean) {
        val p = page.coerceIn(0, max(0, childCount - 1))
        currentPage = p
        val target = p * width
        scroller.forceFinished(true)
        if (!animate || width == 0) {
            scrollTo(target, 0)
            listener?.onPageSettled(p)
        } else {
            val dx = target - scrollX
            val duration = (260 + 160 * abs(dx).toFloat() / max(1, width)).toInt().coerceAtMost(520)
            scroller.startScroll(scrollX, 0, dx, 0, duration)
            postInvalidateOnAnimation()
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            if (scroller.isFinished) listener?.onPageSettled(currentPage) else postInvalidateOnAnimation()
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (width > 0) listener?.onPageScrolled(l.toFloat() / width)
    }

    private fun track(e: MotionEvent) {
        val t = tracker ?: VelocityTracker.obtain().also { tracker = it }
        t.addMovement(e)
    }

    private fun recycleTracker() {
        tracker?.recycle()
        tracker = null
    }

    private fun beginDrag(e: MotionEvent) {
        dragging = true
        movedTap = true
        lastX = e.x
        carry = 0f
        removeCallbacks(longPress)
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (!swipeEnabled) return false
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                lastX = e.x
                carry = 0f
                dragging = !scroller.isFinished
                if (dragging) {
                    scroller.forceFinished(true)
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }

            MotionEvent.ACTION_MOVE -> if (!dragging) {
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) > slop && abs(dx) > abs(dy)) beginDrag(e)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) recycleTracker()
            }
        }
        return dragging
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        track(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                lastX = e.x
                carry = 0f
                movedTap = false
                if (!scroller.isFinished) {
                    scroller.forceFinished(true)
                    dragging = true
                } else {
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong() + 120)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (abs(dx) > slop || abs(dy) > slop) {
                        movedTap = true
                        removeCallbacks(longPress)
                    }
                    if (swipeEnabled && abs(dx) > slop && abs(dx) > abs(dy)) beginDrag(e)
                }
                if (dragging) {
                    var delta = lastX - e.x
                    lastX = e.x
                    val maxX = (childCount - 1) * width
                    if (scrollX + delta < 0 || scrollX + delta > maxX) delta *= 0.35f
                    carry += delta
                    val step = carry.toInt()
                    carry -= step
                    scrollBy(step, 0)
                }
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (dragging) {
                    val t = tracker
                    t?.computeCurrentVelocity(1000)
                    val vx = t?.xVelocity ?: 0f
                    val pos = scrollX.toFloat() / max(1, width)
                    var target = pos.roundToInt()
                    if (vx < -flingMin) target = floor(pos).toInt() + 1
                    else if (vx > flingMin) target = ceil(pos).toInt() - 1
                    setPage(target, true)
                } else if (!movedTap) {
                    listener?.onEmptyTap()
                }
                dragging = false
                recycleTracker()
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) setPage((scrollX.toFloat() / max(1, width)).roundToInt(), true)
                dragging = false
                recycleTracker()
            }
        }
        return true
    }
}

package com.nila.launcher.control

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import com.nila.launcher.R
import com.nila.launcher.core.Fonts
import com.nila.launcher.core.IconFactory
import com.nila.launcher.core.IosColors
import com.nila.launcher.core.dp
import com.nila.launcher.core.dpf
import com.nila.launcher.core.glyph
import com.nila.launcher.core.spf
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

const val TILE_BG = 0x33FFFFFF
const val TILE_OFF_CIRCLE = 0x2EFFFFFF
const val TILE_ON = 0xF2FFFFFF.toInt()

/** Base for every Control Center module: rounded frosted tile + press animation + tap/long press. */
abstract class CcTile(ctx: Context) : View(ctx) {
    protected val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val rect = RectF()
    var circle = false
    var onTap: (() -> Unit)? = null
    var onLong: (() -> Unit)? = null

    protected val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    protected var downX = 0f
    protected var downY = 0f
    protected var longFired = false
    private val longRunnable = Runnable {
        longFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLongPressAt(downX, downY)
    }

    protected fun corner(): Float = min(width, height) * 0.3f

    protected fun drawBg(c: Canvas, color: Int) {
        bgPaint.color = color
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        if (circle) c.drawOval(rect, bgPaint) else c.drawRoundRect(rect, corner(), corner(), bgPaint)
    }

    protected fun drawGlyph(c: Canvas, d: Drawable, cx: Float, cy: Float, size: Float, color: Int) {
        val h = size / 2f
        d.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
        d.setTint(color)
        d.draw(c)
    }

    protected open fun onTapAt(x: Float, y: Float) {
        onTap?.invoke()
    }

    protected open fun onLongPressAt(x: Float, y: Float) {
        onLong?.invoke()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                longFired = false
                animate().scaleX(0.94f).scaleY(0.94f).setDuration(110).start()
                postDelayed(longRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }

            MotionEvent.ACTION_MOVE -> if (abs(e.x - downX) > slop * 2 || abs(e.y - downY) > slop * 2) {
                removeCallbacks(longRunnable)
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRunnable)
                animate().scaleX(1f).scaleY(1f).setDuration(180).start()
                val moved = abs(e.x - downX) > slop * 2 || abs(e.y - downY) > slop * 2
                if (!moved && !longFired) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onTapAt(e.x, e.y)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longRunnable)
                animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            }
        }
        return true
    }
}

/** Single toggle (square or circle). Active = white tile with coloured glyph. */
class ToggleTile(
    ctx: Context,
    private val icon: Drawable,
    private val activeGlyph: Int
) : CcTile(ctx) {
    var active = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    override fun onDraw(c: Canvas) {
        drawBg(c, if (active) TILE_ON else TILE_BG)
        val s = min(width, height) * 0.38f
        drawGlyph(c, icon, width / 2f, height / 2f, s, if (active) activeGlyph else Color.WHITE)
    }
}

/** Wide "Focus" tile: moon in a circle + title + state. */
class FocusTile(ctx: Context) : CcTile(ctx) {
    private val moon = ctx.glyph(R.drawable.ic_moon)
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = ctx.spf(15)
        typeface = Fonts.medium
    }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.spf(12) }

    var active = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    override fun onDraw(c: Canvas) {
        drawBg(c, if (active) TILE_ON else TILE_BG)
        val cy = height / 2f
        val r = height * 0.3f
        val cx = height * 0.5f
        circlePaint.color = if (active) IosColors.INDIGO else TILE_OFF_CIRCLE
        c.drawCircle(cx, cy, r, circlePaint)
        drawGlyph(c, moon, cx, cy, r * 1.1f, Color.WHITE)
        val tx = cx + r + dpf(12)
        titlePaint.color = if (active) 0xFF1C1C1E.toInt() else Color.WHITE
        subPaint.color = if (active) 0xFF636366.toInt() else 0xB3FFFFFF.toInt()
        c.drawText("Do Not Disturb", tx, cy - dpf(2), titlePaint)
        c.drawText(if (active) "On" else "Off", tx, cy + dpf(15), subPaint)
    }
}

/** Airplane / Cellular / Wi-Fi / Bluetooth block. */
class ConnectivityTile(ctx: Context) : CcTile(ctx) {
    val states = BooleanArray(4)
    var onTapIndex: ((Int) -> Unit)? = null
    var onLongIndex: ((Int) -> Unit)? = null

    private val icons = arrayOf(
        ctx.glyph(R.drawable.ic_airplane),
        ctx.glyph(R.drawable.ic_cellular),
        ctx.glyph(R.drawable.ic_wifi),
        ctx.glyph(R.drawable.ic_bluetooth)
    )
    private val colors = intArrayOf(IosColors.ORANGE, IosColors.GREEN, IosColors.BLUE, IosColors.BLUE)
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun center(i: Int, out: FloatArray) {
        out[0] = if (i % 2 == 0) width * 0.27f else width * 0.73f
        out[1] = if (i < 2) height * 0.27f else height * 0.73f
    }

    private val pt = FloatArray(2)

    override fun onDraw(c: Canvas) {
        drawBg(c, TILE_BG)
        val r = min(width, height) * 0.19f
        for (i in 0 until 4) {
            center(i, pt)
            circlePaint.color = if (states[i]) colors[i] else TILE_OFF_CIRCLE
            c.drawCircle(pt[0], pt[1], r, circlePaint)
            drawGlyph(c, icons[i], pt[0], pt[1], r * 1.05f, Color.WHITE)
        }
    }

    private fun indexAt(x: Float, y: Float): Int = (if (x > width / 2f) 1 else 0) + (if (y > height / 2f) 2 else 0)

    override fun onTapAt(x: Float, y: Float) {
        onTapIndex?.invoke(indexAt(x, y))
    }

    override fun onLongPressAt(x: Float, y: Float) {
        onLongIndex?.invoke(indexAt(x, y))
    }
}

/** Now Playing block. */
class MediaTile(ctx: Context) : CcTile(ctx) {
    var title = "Not Playing"
    var artist = ""
    var playing = false
    var art: Bitmap? = null
    var onPrev: (() -> Unit)? = null
    var onPlayPause: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
    var onOpen: (() -> Unit)? = null

    private val play = ctx.glyph(R.drawable.ic_play)
    private val pause = ctx.glyph(R.drawable.ic_pause)
    private val prev = ctx.glyph(R.drawable.ic_prev)
    private val next = ctx.glyph(R.drawable.ic_next)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = ctx.spf(14)
        typeface = Fonts.medium
    }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB3FFFFFF.toInt()
        textSize = ctx.spf(13)
    }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artRect = RectF()

    fun update(t: String, a: String, isPlaying: Boolean, bmp: Bitmap?) {
        title = t
        artist = a
        playing = isPlaying
        art = bmp
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        drawBg(c, TILE_BG)
        val pad = dpf(14)
        var textX = pad
        val bmp = art
        if (bmp != null) {
            val s = dpf(40)
            artRect.set(pad, pad, pad + s, pad + s)
            IconFactory.drawRounded(c, bmp, artRect, dpf(8), artPaint)
            textX = artRect.right + dpf(10)
        }
        val maxW = width - textX - pad
        val t = TextUtils.ellipsize(title, titlePaint, maxW, TextUtils.TruncateAt.END).toString()
        c.drawText(t, textX, pad + dpf(16), titlePaint)
        if (artist.isNotEmpty()) {
            val a = TextUtils.ellipsize(artist, subPaint, maxW, TextUtils.TruncateAt.END).toString()
            c.drawText(a, textX, pad + dpf(34), subPaint)
        }
        val cy = height - height * 0.24f
        drawGlyph(c, prev, width * 0.22f, cy, dpf(22), Color.WHITE)
        drawGlyph(c, if (playing) pause else play, width * 0.5f, cy, dpf(28), Color.WHITE)
        drawGlyph(c, next, width * 0.78f, cy, dpf(22), Color.WHITE)
    }

    override fun onTapAt(x: Float, y: Float) {
        if (y > height * 0.55f) {
            when {
                x < width * 0.36f -> onPrev?.invoke()
                x > width * 0.64f -> onNext?.invoke()
                else -> onPlayPause?.invoke()
            }
            invalidate()
        } else {
            onOpen?.invoke()
        }
    }
}

/** Tall iOS slider (brightness / volume). Drag up/down anywhere on it. */
class SliderTile(ctx: Context, private val icon: Drawable) : View(ctx) {
    var value = 0.5f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }
    var tracking = false
        private set
    var onChange: ((Float) -> Unit)? = null

    /** Return false to block the drag (e.g. permission missing). */
    var onStart: (() -> Boolean)? = null

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TILE_BG }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TILE_ON }
    private val clip = Path()
    private val r = RectF()
    private var lastY = 0f

    override fun onDraw(c: Canvas) {
        val rad = width * 0.32f
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        clip.reset()
        clip.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        c.drawRect(r, bg)
        val top = height * (1f - value)
        c.drawRect(0f, top, width.toFloat(), height.toFloat(), fill)
        c.restore()
        val s = width * 0.36f
        val cy = height - width * 0.45f
        val covered = top < cy - s / 2f
        icon.setBounds((width / 2f - s / 2f).toInt(), (cy - s / 2f).toInt(), (width / 2f + s / 2f).toInt(), (cy + s / 2f).toInt())
        icon.setTint(if (covered) 0xFF8E8E93.toInt() else Color.WHITE)
        icon.draw(c)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (onStart?.invoke() == false) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                tracking = true
                lastY = e.y
                animate().scaleX(1.04f).scaleY(1.02f).setDuration(120).start()
                return true
            }

            MotionEvent.ACTION_MOVE -> if (tracking) {
                val dy = lastY - e.y
                lastY = e.y
                value += dy / max(1, height)
                onChange?.invoke(value)
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
        }
        return true
    }
}

/**
 * Lays the modules out on a 4-column grid, like iOS:
 *  [Connectivity 2x2][Media 2x2]
 *  [Rotation][Cast][Bright 1x2][Volume 1x2]
 *  [Focus 2x1      ]
 *  [Torch][Timer][Calculator][Camera]
 */
class CcPanel(ctx: Context) : ViewGroup(ctx) {
    val conn = ConnectivityTile(ctx)
    val media = MediaTile(ctx)
    val rotation = ToggleTile(ctx, ctx.glyph(R.drawable.ic_rotation_lock), IosColors.RED)
    val cast = ToggleTile(ctx, ctx.glyph(R.drawable.ic_cast), IosColors.BLUE)
    val brightness = SliderTile(ctx, ctx.glyph(R.drawable.ic_sun))
    val volume = SliderTile(ctx, ctx.glyph(R.drawable.ic_speaker))
    val focus = FocusTile(ctx)
    val torch = ToggleTile(ctx, ctx.glyph(R.drawable.ic_flashlight), 0xFF1C1C1E.toInt()).apply { circle = true }
    val timer = ToggleTile(ctx, ctx.glyph(R.drawable.ic_timer), 0xFF1C1C1E.toInt()).apply { circle = true }
    val calc = ToggleTile(ctx, ctx.glyph(R.drawable.ic_calculator), 0xFF1C1C1E.toInt()).apply { circle = true }
    val camera = ToggleTile(ctx, ctx.glyph(R.drawable.ic_camera), 0xFF1C1C1E.toInt()).apply { circle = true }

    /** col, row, spanCols, spanRows for each child, in add order. */
    private val spec = arrayOf(
        intArrayOf(0, 0, 2, 2), intArrayOf(2, 0, 2, 2),
        intArrayOf(0, 2, 1, 1), intArrayOf(1, 2, 1, 1), intArrayOf(2, 2, 1, 2), intArrayOf(3, 2, 1, 2),
        intArrayOf(0, 3, 2, 1),
        intArrayOf(0, 4, 1, 1), intArrayOf(1, 4, 1, 1), intArrayOf(2, 4, 1, 1), intArrayOf(3, 4, 1, 1)
    )

    var topOffset = 0
        set(v) {
            field = v
            requestLayout()
        }

    var onClose: (() -> Unit)? = null

    private val sideMargin = ctx.dp(26)
    private val gap = ctx.dp(15)
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var swiping = false

    init {
        clipChildren = false
        for (v in listOf(conn, media, rotation, cast, brightness, volume, focus, torch, timer, calc, camera)) addView(v)
    }

    private fun unit(w: Int): Int = (w - 2 * sideMargin - 3 * gap) / 4

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val u = unit(w)
        for (i in 0 until childCount) {
            val s = spec[i]
            val cw = s[2] * u + (s[2] - 1) * gap
            val ch = s[3] * u + (s[3] - 1) * gap
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val u = unit(r - l)
        for (i in 0 until childCount) {
            val s = spec[i]
            val x = sideMargin + s[0] * (u + gap)
            val y = topOffset + s[1] * (u + gap)
            val child = getChildAt(i)
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
        }
    }

    // Swipe up anywhere (or tap empty space) closes Control Center.
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                swiping = false
            }

            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - downY
                if (dy < -slop * 2 && abs(dy) > abs(e.x - downX)) {
                    swiping = true
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - downY
                if (dy < -slop * 2) swiping = true
                if (swiping) {
                    translationY = min(0f, dy)
                    alpha = 1f - min(0.6f, -translationY / max(1, height))
                }
            }

            MotionEvent.ACTION_UP -> {
                val dy = e.y - downY
                if (swiping) {
                    if (dy < -dpf(70)) onClose?.invoke()
                    else animate().translationY(0f).alpha(1f).setDuration(180).start()
                } else if (abs(dy) < slop && abs(e.x - downX) < slop) {
                    onClose?.invoke()
                }
                swiping = false
            }

            MotionEvent.ACTION_CANCEL -> {
                swiping = false
                animate().translationY(0f).alpha(1f).setDuration(180).start()
            }
        }
        return true
    }
}

package com.nila.launcher.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.PendingIntent
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioManager
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.nila.launcher.R
import com.nila.launcher.core.Fonts
import com.nila.launcher.core.IconFactory
import com.nila.launcher.core.IosColors
import com.nila.launcher.core.dpf
import com.nila.launcher.core.glyph
import com.nila.launcher.core.lerp
import com.nila.launcher.core.spf
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The Dynamic Island pill. Lives in its own small overlay window at the top of the screen
 * and morphs between states: idle, music, call, charging, silent switch, notification, expanded player.
 */
class IslandView(ctx: Context, private val host: Host) : View(ctx) {

    interface Host {
        fun requestWindowSize(w: Int, h: Int)
        fun sendIntent(pi: PendingIntent?)
        fun openPackage(pkg: String)
    }

    enum class Mode { HIDDEN, IDLE, MEDIA, CALL, CHARGING, RINGER, NOTIF, INCOMING, MEDIA_EXPANDED }

    var screenWidth: Int = resources.displayMetrics.widthPixels

    var idleVisible = true
        set(v) {
            field = v
            updateMode()
        }

    var suppressed = false
        set(v) {
            if (field != v) {
                field = v
                updateMode()
            }
        }

    var mode = Mode.HIDDEN
        private set

    private var media: IslandHub.Media? = null
    private var call: IslandHub.Call? = null
    private var notif: IslandHub.Notif? = null
    private var popup: Mode? = null
    private var mediaGrace = false
    private var chargePct = 0
    private var ringerMode = AudioManager.RINGER_MODE_NORMAL

    private val pillH = dpf(28)

    // animated geometry
    private var curW = 0f
    private var curH = 0f
    private var curR = 0f
    private var fromW = 0f
    private var fromH = 0f
    private var fromR = 0f
    private var toW = 0f
    private var toH = 0f
    private var toR = 0f
    private var contentAlpha = 1f
    private var anim: ValueAnimator? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dpf(1.4f)
    }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Fonts.medium
        textSize = ctx.spf(15)
    }
    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFAEAEB2.toInt()
        typeface = Fonts.regular
        textSize = ctx.spf(13.5f)
    }
    private val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Fonts.medium
        textSize = ctx.spf(13.5f)
    }

    private val icPhone = ctx.glyph(R.drawable.ic_phone)
    private val icMusic = ctx.glyph(R.drawable.ic_music)
    private val icBell = ctx.glyph(R.drawable.ic_bell)
    private val icBellSlash = ctx.glyph(R.drawable.ic_bell_slash)
    private val icPlay = ctx.glyph(R.drawable.ic_play)
    private val icPause = ctx.glyph(R.drawable.ic_pause)
    private val icNext = ctx.glyph(R.drawable.ic_next)
    private val icPrev = ctx.glyph(R.drawable.ic_prev)
    private val icBolt = ctx.glyph(R.drawable.ic_bolt)

    private val pill = RectF()
    private val tmp = RectF()
    private val prevHit = RectF()
    private val playHit = RectF()
    private val nextHit = RectF()
    private val answerHit = RectF()
    private val declineHit = RectF()

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var longFired = false

    private val popupTimeout = Runnable {
        popup = null
        updateMode()
    }
    private val graceEnd = Runnable {
        mediaGrace = false
        updateMode()
    }
    private val longPress = Runnable {
        longFired = true
        if (mode == Mode.MEDIA) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showPopup(Mode.MEDIA_EXPANDED, 8000)
        }
    }

    // ---------------------------------------------------------------- public API

    fun setMedia(m: IslandHub.Media?) {
        val wasPlaying = media?.playing == true
        media = m
        if (m == null) {
            mediaGrace = false
            removeCallbacks(graceEnd)
            if (popup == Mode.MEDIA_EXPANDED) popup = null
        } else if (m.playing) {
            mediaGrace = false
            removeCallbacks(graceEnd)
        } else if (wasPlaying) {
            // Keep the music pill a few seconds after pausing, like iOS.
            mediaGrace = true
            removeCallbacks(graceEnd)
            postDelayed(graceEnd, 6000)
        }
        updateMode()
    }

    fun setCall(c: IslandHub.Call?) {
        call = c
        updateMode()
    }

    fun showNotification(n: IslandHub.Notif) {
        if (call?.incoming == true) return
        notif = n
        showPopup(Mode.NOTIF, 4500)
    }

    fun showCharging(pct: Int) {
        chargePct = pct
        showPopup(Mode.CHARGING, 2800)
    }

    fun showRinger(mode: Int) {
        ringerMode = mode
        showPopup(Mode.RINGER, 2000)
    }

    fun dismissPopup() {
        removeCallbacks(popupTimeout)
        popup = null
        updateMode()
    }

    private fun showPopup(m: Mode, ms: Long) {
        popup = m
        removeCallbacks(popupTimeout)
        postDelayed(popupTimeout, ms)
        updateMode()
    }

    // ---------------------------------------------------------------- state machine

    private fun computeMode(): Mode {
        if (call?.incoming == true) return Mode.INCOMING
        if (suppressed) return Mode.HIDDEN
        popup?.let { return it }
        if (call != null) return Mode.CALL
        val m = media
        if (m != null && (m.playing || mediaGrace)) return Mode.MEDIA
        return if (idleVisible) Mode.IDLE else Mode.HIDDEN
    }

    fun updateMode() {
        val m = computeMode()
        if (m == mode) {
            invalidate()
            return
        }
        mode = m
        animateTo(m)
    }

    private fun targetSize(m: Mode): FloatArray {
        val wide = screenWidth - dpf(20)
        return when (m) {
            Mode.HIDDEN -> floatArrayOf(0f, 0f, 0f)
            Mode.IDLE -> floatArrayOf(dpf(100), pillH, pillH / 2f)
            Mode.MEDIA -> floatArrayOf(dpf(212), pillH, pillH / 2f)
            Mode.CALL -> floatArrayOf(dpf(204), pillH, pillH / 2f)
            Mode.CHARGING -> floatArrayOf(min(screenWidth - dpf(60), dpf(330)), dpf(36), dpf(18))
            Mode.RINGER -> floatArrayOf(dpf(226), dpf(36), dpf(18))
            Mode.NOTIF -> floatArrayOf(wide, dpf(76), dpf(36))
            Mode.INCOMING -> floatArrayOf(wide, dpf(84), dpf(42))
            Mode.MEDIA_EXPANDED -> floatArrayOf(wide, dpf(180), dpf(44))
        }
    }

    private fun windowFor(w: Float, h: Float): IntArray =
        intArrayOf(max(2, ceil(w).toInt() + 4), max(2, ceil(h).toInt() + 4))

    private fun animateTo(m: Mode) {
        val t = targetSize(m)
        anim?.cancel()
        fromW = curW
        fromH = curH
        fromR = curR
        toW = t[0]
        toH = t[1]
        toR = t[2]
        val growing = toW * toH >= fromW * fromH
        // Room for the spring overshoot while animating.
        val over = 1.12f
        val win = windowFor(max(fromW, toW * over), max(fromH, toH * over))
        host.requestWindowSize(win[0], win[1])
        contentAlpha = 0f
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = if (growing) 480L else 340L
        a.interpolator = if (growing) OvershootInterpolator(1.05f) else DecelerateInterpolator(1.6f)
        a.addUpdateListener { va ->
            val f = va.animatedValue as Float
            curW = max(0f, lerp(fromW, toW, f))
            curH = max(0f, lerp(fromH, toH, f))
            curR = max(0f, lerp(fromR, toR, f))
            contentAlpha = ((va.animatedFraction - 0.35f) / 0.5f).coerceIn(0f, 1f)
            invalidate()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (anim !== animation) return
                curW = toW
                curH = toH
                curR = toR
                contentAlpha = 1f
                val w = windowFor(toW, toH)
                host.requestWindowSize(w[0], w[1])
                invalidate()
            }
        })
        anim = a
        a.start()
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        if (curW < 2f || curH < 2f) return
        val left = (width - curW) / 2f
        pill.set(left, 0f, left + curW, curH)
        c.drawRoundRect(pill, curR, curR, bgPaint)
        if (contentAlpha <= 0.02f) {
            if (needsTicking()) postInvalidateDelayed(50)
            return
        }
        val alpha = (contentAlpha * 255).toInt()
        c.save()
        c.clipRect(pill)
        when (mode) {
            Mode.MEDIA -> drawMediaCompact(c, alpha)
            Mode.CALL -> drawCallCompact(c, alpha)
            Mode.CHARGING -> drawCharging(c, alpha)
            Mode.RINGER -> drawRinger(c, alpha)
            Mode.NOTIF -> drawNotif(c, alpha)
            Mode.INCOMING -> drawIncoming(c, alpha)
            Mode.MEDIA_EXPANDED -> drawMediaExpanded(c, alpha)
            Mode.IDLE, Mode.HIDDEN -> {}
        }
        c.restore()
        if (needsTicking()) postInvalidateDelayed(if (mode == Mode.CALL) 1000L else 50L)
    }

    private fun needsTicking(): Boolean =
        ((mode == Mode.MEDIA || mode == Mode.MEDIA_EXPANDED) && media?.playing == true) || mode == Mode.CALL

    private fun drawGlyph(c: Canvas, d: android.graphics.drawable.Drawable, cx: Float, cy: Float, size: Float, color: Int, alpha: Int) {
        val h = size / 2f
        d.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
        d.setTint(color)
        d.alpha = alpha
        d.draw(c)
    }

    private fun drawBars(c: Canvas, right: Float, cy: Float, maxH: Float, color: Int, alpha: Int) {
        val playing = media?.playing == true
        val barW = dpf(2.8f)
        val gap = dpf(2.4f)
        val t = SystemClock.uptimeMillis() / 1000f
        fillPaint.color = color
        fillPaint.alpha = alpha
        val speeds = floatArrayOf(7.1f, 9.3f, 6.2f, 8.4f)
        val phases = floatArrayOf(0f, 1.3f, 2.1f, 0.7f)
        for (i in 0 until 4) {
            val h = if (playing) maxH * (0.3f + 0.7f * abs(sin(t * speeds[i] + phases[i]))) else maxH * 0.25f
            val x = right - (4 - i) * (barW + gap)
            tmp.set(x, cy - h / 2f, x + barW, cy + h / 2f)
            c.drawRoundRect(tmp, barW / 2f, barW / 2f, fillPaint)
        }
    }

    private fun drawArt(c: Canvas, l: Float, t: Float, s: Float, radius: Float, alpha: Int) {
        val art = media?.art
        tmp.set(l, t, l + s, t + s)
        if (art != null) {
            bmpPaint.alpha = alpha
            IconFactory.drawRounded(c, art, tmp, radius, bmpPaint)
        } else {
            fillPaint.color = 0xFF2C2C2E.toInt()
            fillPaint.alpha = alpha
            c.drawRoundRect(tmp, radius, radius, fillPaint)
            drawGlyph(c, icMusic, tmp.centerX(), tmp.centerY(), s * 0.6f, media?.accent ?: Color.WHITE, alpha)
        }
    }

    private fun drawMediaCompact(c: Canvas, alpha: Int) {
        val s = curH - dpf(8)
        drawArt(c, pill.left + dpf(5), pill.top + dpf(4), s, dpf(6), alpha)
        drawBars(c, pill.right - dpf(10), pill.centerY(), curH * 0.42f, media?.accent ?: IosColors.GREEN, alpha)
    }

    private fun elapsed(start: Long): String {
        val sec = max(0L, (System.currentTimeMillis() - start) / 1000)
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    private fun drawCallCompact(c: Canvas, alpha: Int) {
        drawGlyph(c, icPhone, pill.left + dpf(18), pill.centerY(), dpf(15), IosColors.GREEN, alpha)
        val cl = call ?: return
        smallPaint.color = IosColors.GREEN
        smallPaint.alpha = alpha
        smallPaint.textAlign = Paint.Align.RIGHT
        c.drawText(elapsed(cl.startTime), pill.right - dpf(14), pill.centerY() + dpf(5), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawCharging(c: Canvas, alpha: Int) {
        smallPaint.color = Color.WHITE
        smallPaint.alpha = alpha
        smallPaint.textAlign = Paint.Align.LEFT
        c.drawText("Charging", pill.left + dpf(18), pill.centerY() + dpf(5), smallPaint)

        // Battery outline + green fill
        val bw = dpf(27)
        val bh = dpf(13)
        val right = pill.right - dpf(18)
        tmp.set(right - bw, pill.centerY() - bh / 2f, right, pill.centerY() + bh / 2f)
        strokePaint.color = 0x99FFFFFF.toInt()
        strokePaint.alpha = (alpha * 0.6f).toInt()
        c.drawRoundRect(tmp, dpf(3.5f), dpf(3.5f), strokePaint)
        val inner = RectF(tmp)
        inner.inset(dpf(2), dpf(2))
        inner.right = inner.left + inner.width() * (chargePct.coerceIn(0, 100) / 100f)
        fillPaint.color = IosColors.GREEN
        fillPaint.alpha = alpha
        c.drawRoundRect(inner, dpf(2), dpf(2), fillPaint)
        tmp.set(right + dpf(1.5f), pill.centerY() - dpf(2.5f), right + dpf(3), pill.centerY() + dpf(2.5f))
        c.drawRoundRect(tmp, dpf(1), dpf(1), strokePaint)
        drawGlyph(c, icBolt, right - bw / 2f, pill.centerY(), dpf(11), Color.WHITE, alpha)

        smallPaint.color = IosColors.GREEN
        smallPaint.alpha = alpha
        smallPaint.textAlign = Paint.Align.RIGHT
        c.drawText("$chargePct%", right - bw - dpf(8), pill.centerY() + dpf(5), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawRinger(c: Canvas, alpha: Int) {
        val silent = ringerMode == AudioManager.RINGER_MODE_SILENT
        val vibrate = ringerMode == AudioManager.RINGER_MODE_VIBRATE
        val icon = if (silent || vibrate) icBellSlash else icBell
        val color = if (silent || vibrate) IosColors.RED else Color.WHITE
        drawGlyph(c, icon, pill.left + dpf(22), pill.centerY(), dpf(17), color, alpha)
        smallPaint.color = if (silent || vibrate) IosColors.RED else Color.WHITE
        smallPaint.alpha = alpha
        smallPaint.textAlign = Paint.Align.RIGHT
        val label = when {
            silent -> "Silent"
            vibrate -> "Vibrate"
            else -> "Ring"
        }
        c.drawText(label, pill.right - dpf(18), pill.centerY() + dpf(5), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawNotif(c: Canvas, alpha: Int) {
        val n = notif ?: return
        val s = dpf(44)
        val l = pill.left + dpf(16)
        val t = pill.centerY() - s / 2f
        val icon = n.icon
        if (icon != null) {
            bmpPaint.alpha = alpha
            tmp.set(l, t, l + s, t + s)
            c.drawBitmap(icon, null, tmp, bmpPaint)
        }
        val tx = l + s + dpf(12)
        val maxW = pill.right - dpf(22) - tx
        titlePaint.alpha = alpha
        bodyPaint.alpha = alpha
        val title = TextUtils.ellipsize(n.title, titlePaint, maxW, TextUtils.TruncateAt.END).toString()
        val body = TextUtils.ellipsize(n.text.replace('\n', ' '), bodyPaint, maxW, TextUtils.TruncateAt.END).toString()
        c.drawText(title, tx, pill.centerY() - dpf(3), titlePaint)
        c.drawText(body, tx, pill.centerY() + dpf(16), bodyPaint)
    }

    private fun drawIncoming(c: Canvas, alpha: Int) {
        val cl = call ?: return
        val r = dpf(22)
        // avatar
        val ax = pill.left + dpf(16) + r
        fillPaint.color = 0xFF48484A.toInt()
        fillPaint.alpha = alpha
        c.drawCircle(ax, pill.centerY(), r, fillPaint)
        titlePaint.alpha = alpha
        titlePaint.textAlign = Paint.Align.CENTER
        c.drawText(cl.name.take(1).uppercase(), ax, pill.centerY() + dpf(6), titlePaint)
        titlePaint.textAlign = Paint.Align.LEFT

        // buttons
        val acceptCx = pill.right - dpf(16) - r
        val declineCx = acceptCx - 2 * r - dpf(12)
        answerHit.set(acceptCx - r, pill.centerY() - r, acceptCx + r, pill.centerY() + r)
        declineHit.set(declineCx - r, pill.centerY() - r, declineCx + r, pill.centerY() + r)
        fillPaint.color = IosColors.RED
        fillPaint.alpha = alpha
        c.drawCircle(declineCx, pill.centerY(), r, fillPaint)
        fillPaint.color = IosColors.GREEN
        fillPaint.alpha = alpha
        c.drawCircle(acceptCx, pill.centerY(), r, fillPaint)
        c.save()
        c.rotate(135f, declineCx, pill.centerY())
        drawGlyph(c, icPhone, declineCx, pill.centerY(), r * 1.05f, Color.WHITE, alpha)
        c.restore()
        drawGlyph(c, icPhone, acceptCx, pill.centerY(), r * 1.05f, Color.WHITE, alpha)

        // text
        val tx = ax + r + dpf(12)
        val maxW = declineCx - r - dpf(10) - tx
        bodyPaint.alpha = alpha
        c.drawText("Incoming call", tx, pill.centerY() - dpf(6), bodyPaint)
        val name = TextUtils.ellipsize(cl.name, titlePaint, maxW, TextUtils.TruncateAt.END).toString()
        c.drawText(name, tx, pill.centerY() + dpf(15), titlePaint)
    }

    private fun drawMediaExpanded(c: Canvas, alpha: Int) {
        val m = media
        val s = dpf(58)
        val l = pill.left + dpf(20)
        val t = pill.top + dpf(20)
        drawArt(c, l, t, s, dpf(12), alpha)
        val tx = l + s + dpf(14)
        val maxW = pill.right - dpf(70) - tx
        titlePaint.alpha = alpha
        bodyPaint.alpha = alpha
        val title = TextUtils.ellipsize(m?.title ?: "", titlePaint, maxW, TextUtils.TruncateAt.END).toString()
        val artist = TextUtils.ellipsize(m?.artist ?: "", bodyPaint, maxW, TextUtils.TruncateAt.END).toString()
        c.drawText(title, tx, t + dpf(24), titlePaint)
        c.drawText(artist, tx, t + dpf(46), bodyPaint)
        drawBars(c, pill.right - dpf(22), t + s / 2f, dpf(20), m?.accent ?: IosColors.GREEN, alpha)

        val cy = pill.bottom - dpf(44)
        val cx = pill.centerX()
        val gap = dpf(78)
        drawGlyph(c, icPrev, cx - gap, cy, dpf(30), Color.WHITE, alpha)
        drawGlyph(c, if (m?.playing == true) icPause else icPlay, cx, cy, dpf(36), Color.WHITE, alpha)
        drawGlyph(c, icNext, cx + gap, cy, dpf(30), Color.WHITE, alpha)
        val hr = dpf(30)
        prevHit.set(cx - gap - hr, cy - hr, cx - gap + hr, cy + hr)
        playHit.set(cx - hr, cy - hr, cx + hr, cy + hr)
        nextHit.set(cx + gap - hr, cy - hr, cx + gap + hr, cy + hr)
    }

    // ---------------------------------------------------------------- touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                if (popup == Mode.MEDIA_EXPANDED || popup == Mode.NOTIF) dismissPopup()
                return false
            }

            MotionEvent.ACTION_DOWN -> {
                if (mode == Mode.HIDDEN || !pill.contains(e.x, e.y)) return false
                downX = e.x
                downY = e.y
                longFired = false
                postDelayed(longPress, 420)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (downY - e.y > dpf(18) && !longFired) {
                    removeCallbacks(longPress)
                    longFired = true
                    if (popup != null) dismissPopup()
                }
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (!longFired && abs(e.x - downX) < slop && abs(e.y - downY) < slop) onTap(e.x, e.y)
            }

            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }

    private fun openMediaApp() {
        val m = media ?: return
        val pi = m.controller.sessionActivity
        if (pi != null) host.sendIntent(pi) else host.openPackage(m.pkg)
    }

    private fun onTap(x: Float, y: Float) {
        when (mode) {
            Mode.IDLE -> bounce()
            Mode.MEDIA -> openMediaApp()
            Mode.MEDIA_EXPANDED -> {
                val m = media
                val controls = m?.controller?.transportControls
                when {
                    prevHit.contains(x, y) -> controls?.skipToPrevious()
                    playHit.contains(x, y) -> if (m?.playing == true) controls?.pause() else controls?.play()
                    nextHit.contains(x, y) -> controls?.skipToNext()
                    else -> {
                        openMediaApp()
                        dismissPopup()
                        return
                    }
                }
                removeCallbacks(popupTimeout)
                postDelayed(popupTimeout, 8000)
            }

            Mode.CALL -> host.sendIntent(call?.contentIntent)
            Mode.INCOMING -> {
                val cl = call
                when {
                    answerHit.contains(x, y) -> host.sendIntent(cl?.answer ?: cl?.contentIntent)
                    declineHit.contains(x, y) -> host.sendIntent(cl?.decline)
                    else -> host.sendIntent(cl?.contentIntent)
                }
            }

            Mode.NOTIF -> {
                host.sendIntent(notif?.intent)
                dismissPopup()
            }

            Mode.CHARGING, Mode.RINGER -> dismissPopup()
            Mode.HIDDEN -> {}
        }
    }

    private fun bounce() {
        animate().scaleX(1.08f).scaleY(1.08f).setDuration(110).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(OvershootInterpolator(2f)).start()
        }.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        anim?.cancel()
        removeCallbacks(popupTimeout)
        removeCallbacks(graceEnd)
        removeCallbacks(longPress)
    }
}

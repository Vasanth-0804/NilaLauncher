package com.nila.launcher.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * Turns any Android app icon into an iOS-style "squircle" (continuous-corner) icon.
 */
object IconFactory {

    /** Home-screen icon size: about 15% of the screen width, like an iPhone. */
    fun iconSizePx(ctx: Context): Int {
        val dm = ctx.resources.displayMetrics
        val shortSide = min(dm.widthPixels, dm.heightPixels)
        return min((shortSide * 0.152f).toInt(), ctx.dp(68))
    }

    /** Superellipse |x|^5 + |y|^5 = 1 — very close to the iOS icon outline. */
    fun squircle(size: Float, left: Float = 0f, top: Float = 0f): Path {
        val path = Path()
        val r = size / 2f
        val n = 5.0
        val steps = 144
        for (i in 0 until steps) {
            val t = 2.0 * PI * i / steps
            val c = cos(t)
            val s = sin(t)
            val x = left + r + r * (sign(c) * abs(c).pow(2.0 / n)).toFloat()
            val y = top + r + r * (sign(s) * abs(s).pow(2.0 / n)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    fun render(d: Drawable, px: Int): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.save()
        c.clipPath(squircle(px.toFloat()))
        if (d is AdaptiveIconDrawable) {
            // Adaptive icon layers are 1.5x the visible area (108dp vs 72dp).
            val inset = px / 4
            val bg = d.background
            if (bg != null) {
                bg.setBounds(-inset, -inset, px + inset, px + inset)
                bg.draw(c)
            } else {
                c.drawColor(Color.WHITE)
            }
            val fg = d.foreground
            if (fg != null) {
                fg.setBounds(-inset, -inset, px + inset, px + inset)
                fg.draw(c)
            }
        } else {
            // Old-style icon: put it on a white tile, like iOS does for odd shapes.
            c.drawColor(Color.WHITE)
            val pad = (px * 0.14f).toInt()
            d.setBounds(pad, pad, px - pad, px - pad)
            d.draw(c)
        }
        c.restore()
        return bmp
    }

    private val clipPath = Path()
    private val src = Rect()

    /** Draws a bitmap centre-cropped into [dst] with rounded corners. Main thread only. */
    fun drawRounded(c: Canvas, bmp: Bitmap, dst: RectF, radius: Float, paint: Paint) {
        val bw = bmp.width
        val bh = bmp.height
        val side = min(bw, bh)
        src.set((bw - side) / 2, (bh - side) / 2, (bw + side) / 2, (bh + side) / 2)
        c.save()
        clipPath.reset()
        clipPath.addRoundRect(dst, radius, radius, Path.Direction.CW)
        c.clipPath(clipPath)
        c.drawBitmap(bmp, src, dst, paint)
        c.restore()
    }
}

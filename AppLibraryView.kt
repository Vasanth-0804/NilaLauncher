package com.nila.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import com.nila.launcher.R
import com.nila.launcher.core.AppInfo
import com.nila.launcher.core.Categories
import com.nila.launcher.core.Fonts
import com.nila.launcher.core.IconFactory
import com.nila.launcher.core.dp
import com.nila.launcher.core.dpf
import com.nila.launcher.core.glyph
import com.nila.launcher.core.roundRect
import kotlin.math.abs
import kotlin.math.min

/** The last Home page: apps grouped into smart folders, like the iOS App Library. */
class AppLibraryView(ctx: Context, private val host: Host) : FrameLayout(ctx) {

    interface Host {
        fun launchApp(app: AppInfo, from: View?)
        fun openFolder(title: String, apps: List<AppInfo>)
        fun openLibrarySearch()
        fun libraryLongPress(app: AppInfo)
    }

    private val scroll = ScrollView(ctx)
    private val column = LinearLayout(ctx)
    private val grid = LinearLayout(ctx)

    init {
        setBackgroundColor(0x38000000)
        scroll.isVerticalScrollBarEnabled = false
        scroll.clipToPadding = false
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        column.orientation = LinearLayout.VERTICAL
        scroll.addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val search = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundRect(0x33FFFFFF, dpf(12))
            isClickable = true
            setOnClickListener { host.openLibrarySearch() }
            val icon = ImageView(ctx).apply {
                setImageDrawable(ctx.glyph(R.drawable.ic_search).also { it.setTint(0xB3FFFFFF.toInt()) })
            }
            addView(icon, LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) })
            val label = TextView(ctx).apply {
                text = "App Library"
                setTextColor(0xB3FFFFFF.toInt())
                textSize = 16f
                typeface = Fonts.regular
                maxLines = 1
            }
            addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        column.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
            setMargins(dp(20), 0, dp(20), dp(20))
        })
        grid.orientation = LinearLayout.VERTICAL
        column.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    fun setInsets(top: Int, bottom: Int) {
        column.setPadding(0, top + dp(12), 0, bottom + dp(28))
    }

    fun scrollToTop() {
        scroll.scrollTo(0, 0)
    }

    fun setApps(apps: List<AppInfo>, recentKeys: List<String>) {
        grid.removeAllViews()
        if (apps.isEmpty()) return
        val byKey = apps.associateBy { it.key }
        val groups = ArrayList<Pair<String, List<AppInfo>>>()
        val suggestions = recentKeys.mapNotNull { byKey[it] }.take(8).ifEmpty { apps.take(4) }
        groups.add(Categories.SUGGESTIONS to suggestions)
        groups.add(Categories.RECENTLY_ADDED to apps.sortedByDescending { it.installTime }.take(12))
        apps.groupBy { it.category }.entries
            .sortedByDescending { it.value.size }
            .forEach { groups.add(it.key to it.value) }

        var i = 0
        while (i < groups.size) {
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            row.addView(cell(groups[i]), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            })
            if (i + 1 < groups.size) {
                row.addView(cell(groups[i + 1]), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                })
            } else {
                row.addView(Space(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) })
            }
            grid.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(20), 0, dp(20), dp(14))
            })
            i += 2
        }
    }

    private fun cell(group: Pair<String, List<AppInfo>>): View {
        val (title, list) = group
        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        val tile = FolderTile(context, list, showFour = title == Categories.SUGGESTIONS) { app, v ->
            if (app != null) host.launchApp(app, v) else host.openFolder(title, list)
        }
        tile.onLongPressApp = { host.libraryLongPress(it) }
        col.addView(tile, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val label = TextView(context).apply {
            text = title
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 12f
            typeface = Fonts.regular
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(dpf(3), 0f, dpf(0.5f), 0x66000000)
        }
        col.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        return col
    }
}

/**
 * A square App Library folder: 3 big icons (tap = open app) + a cluster of 4 small icons
 * (tap = open the whole folder).
 */
class FolderTile(
    ctx: Context,
    private val apps: List<AppInfo>,
    private val showFour: Boolean,
    private val onTap: (AppInfo?, View) -> Unit
) : View(ctx) {

    var onLongPressApp: ((AppInfo) -> Unit)? = null

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2EFFFFFF }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val r = RectF()
    private val small = RectF()
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var downQuad = -1
    private var longFired = false

    private val clustered: Boolean get() = !showFour && apps.size > 4
    private val bigCount: Int get() = if (clustered) 3 else min(4, apps.size)

    private val longPress = Runnable {
        if (downQuad in 0 until bigCount) {
            longFired = true
            animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPressApp?.invoke(apps[downQuad])
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w)
    }

    private fun quad(q: Int, out: RectF) {
        val pad = width * 0.1f
        val gap = width * 0.075f
        val s = (width - 2 * pad - gap) / 2f
        val col = q % 2
        val row = q / 2
        val l = pad + col * (s + gap)
        val t = pad + row * (s + gap)
        out.set(l, t, l + s, t + s)
    }

    override fun onDraw(c: Canvas) {
        val rad = width * 0.2f
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawRoundRect(r, rad, rad, bg)
        for (q in 0 until bigCount) {
            quad(q, r)
            c.drawBitmap(apps[q].icon, null, r, bmpPaint)
        }
        if (clustered) {
            quad(3, r)
            val g = r.width() * 0.12f
            val s = (r.width() - g) / 2f
            for (k in 0 until min(4, apps.size - 3)) {
                val cx = k % 2
                val cy = k / 2
                val l = r.left + cx * (s + g)
                val t = r.top + cy * (s + g)
                small.set(l, t, l + s, t + s)
                c.drawBitmap(apps[3 + k].icon, null, small, bmpPaint)
            }
        }
    }

    private fun quadAt(x: Float, y: Float): Int {
        val col = if (x > width / 2f) 1 else 0
        val row = if (y > height / 2f) 1 else 0
        return row * 2 + col
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                downQuad = quadAt(e.x, e.y)
                longFired = false
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(120).start()
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }

            MotionEvent.ACTION_MOVE -> if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) {
                removeCallbacks(longPress)
                animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                animate().scaleX(1f).scaleY(1f).setDuration(160).start()
                val moved = abs(e.x - downX) > slop || abs(e.y - downY) > slop
                if (!moved && !longFired) {
                    val q = downQuad
                    if (q in 0 until bigCount) onTap(apps[q], this) else onTap(null, this)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
        }
        return true
    }
}

/** Full-screen view of one App Library folder. */
class FolderOverlay(
    ctx: Context,
    title: String,
    apps: List<AppInfo>,
    private val launch: (AppInfo, View) -> Unit,
    private val longPress: (AppInfo) -> Unit,
    private val onClosed: () -> Unit
) : FrameLayout(ctx) {

    private val content = LinearLayout(ctx)
    private var closing = false

    init {
        setBackgroundColor(0x59000000)
        isClickable = true
        setOnClickListener { close() }

        content.orientation = LinearLayout.VERTICAL
        content.gravity = Gravity.CENTER_HORIZONTAL

        val titleView = TextView(ctx).apply {
            text = title
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 28f
            typeface = Fonts.bold
            gravity = Gravity.CENTER
        }
        content.addView(titleView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(18)
        })

        val iconSize = IconFactory.iconSizePx(ctx)
        val gridView = SimpleGrid(ctx, 4, iconSize + dp(32))
        gridView.setPadding(dp(10), dp(18), dp(10), dp(12))
        val cb = SimpleIconCallbacks({ v -> launch(v.app, v) }, { v -> longPress(v.app) })
        for (a in apps) {
            val v = AppIconView(ctx, a, true)
            v.callbacks = cb
            gridView.addView(v)
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.62f).toInt()
        val panel = MaxHeightScrollView(ctx, maxH).apply {
            isVerticalScrollBarEnabled = false
            background = roundRect(0x38FFFFFF, dpf(34))
            clipToOutline = true
            isClickable = true
            addView(gridView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        content.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            leftMargin = dp(24)
            rightMargin = dp(24)
        })

        alpha = 0f
        content.scaleX = 0.86f
        content.scaleY = 0.86f
        animate().alpha(1f).setDuration(180).start()
        content.animate().scaleX(1f).scaleY(1f).setDuration(260)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start()
    }

    fun close() {
        if (closing) return
        closing = true
        content.animate().scaleX(0.9f).scaleY(0.9f).setDuration(160).start()
        animate().alpha(0f).setDuration(160).withEndAction {
            (parent as? ViewGroup)?.removeView(this)
            onClosed()
        }.start()
    }
}

package com.nila.launcher.home

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.RenderEffect
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.nila.launcher.control.ControlCenterActivity
import com.nila.launcher.core.AppInfo
import com.nila.launcher.core.AppRepo
import com.nila.launcher.core.Fonts
import com.nila.launcher.core.Prefs
import com.nila.launcher.core.barInsets
import com.nila.launcher.core.dp
import com.nila.launcher.core.dpf
import com.nila.launcher.core.goEdgeToEdge
import com.nila.launcher.core.roundRect
import com.nila.launcher.core.startSafely
import com.nila.launcher.search.SearchActivity
import kotlin.math.max
import kotlin.math.min

class HomeActivity : Activity(),
    AppIconView.Callbacks,
    PagedView.Listener,
    DragLayer.Callback,
    AppLibraryView.Host {

    private lateinit var root: DragLayer
    private lateinit var pager: PagedView
    private lateinit var dock: DockView
    private lateinit var indicator: PageIndicator
    private lateinit var doneButton: TextView
    private lateinit var library: AppLibraryView
    private lateinit var store: LayoutStore

    private val pageViews = ArrayList<CellLayout>()
    private val iconViews = HashMap<String, AppIconView>()
    private var placeholder: View? = null
    private var folder: FolderOverlay? = null

    private var jiggle = false
    private var hasFocus = false
    private var showLabels = true
    private var insetTop = 0
    private var insetBottom = 0
    private var dockHeight = 0
    private var iconSize = 0

    private val tmpA = IntArray(2)
    private val tmpB = IntArray(2)

    private val appsListener: () -> Unit = { onAppsChanged() }

    // ------------------------------------------------------------------ setup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LayoutStore(this)
        showLabels = Prefs.get(this, Prefs.SHOW_LABELS)
        iconSize = com.nila.launcher.core.IconFactory.iconSizePx(this)
        dockHeight = iconSize + dp(30)

        root = DragLayer(this)
        root.callback = this

        pager = PagedView(this)
        pager.listener = this
        root.addView(pager, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        indicator = PageIndicator(this)
        root.addView(indicator, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(18), Gravity.BOTTOM))

        dock = DockView(this)
        dock.setPadding(dp(10), 0, dp(10), 0)
        root.addView(dock, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dockHeight, Gravity.BOTTOM).apply {
            leftMargin = dp(10)
            rightMargin = dp(10)
        })

        doneButton = TextView(this).apply {
            text = "Done"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            typeface = Fonts.bold
            background = roundRect(0x47FFFFFF, dpf(16))
            setPadding(dp(16), dp(6), dp(16), dp(6))
            visibility = View.GONE
            setOnClickListener { exitJiggle() }
        }
        root.addView(doneButton, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END
        ).apply { rightMargin = dp(18) })

        library = AppLibraryView(this, this)

        setContentView(root)
        goEdgeToEdge(lightBars = false)

        root.setOnApplyWindowInsetsListener { _, insets ->
            val b = insets.barInsets()
            insetTop = b[1]
            insetBottom = b[3]
            applyInsets()
            insets
        }

        AppRepo.addListener(appsListener)
        AppRepo.ensureLoaded(this)
        if (AppRepo.loaded) onAppsChanged()
    }

    override fun onDestroy() {
        AppRepo.removeListener(appsListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        val labels = Prefs.get(this, Prefs.SHOW_LABELS)
        val reset = Prefs.get(this, Prefs.RESET_LAYOUT)
        if (reset) {
            Prefs.set(this, Prefs.RESET_LAYOUT, false)
            store.reset()
            if (jiggle) exitJiggle()
        }
        if (labels != showLabels || reset) {
            showLabels = labels
            onAppsChanged()
        } else if (AppRepo.loaded) {
            library.setApps(AppRepo.apps, AppRepo.recents(this))
        }
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        hasFocus = focus
    }

    /** Home button / home gesture. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val alreadyOnHome = hasFocus &&
            (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) != Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT
        if (folder != null) {
            folder?.close()
            return
        }
        if (jiggle) {
            exitJiggle()
            return
        }
        if (alreadyOnHome) {
            // iOS: pressing Home on the Home Screen goes back to page 1.
            pager.setPage(0, true)
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            folder != null -> folder?.close()
            jiggle -> exitJiggle()
            pager.currentPage != 0 -> pager.setPage(0, true)
        }
    }

    private fun applyInsets() {
        val dlp = dock.layoutParams as FrameLayout.LayoutParams
        dlp.bottomMargin = insetBottom + dp(8)
        dock.layoutParams = dlp

        val ilp = indicator.layoutParams as FrameLayout.LayoutParams
        ilp.bottomMargin = dlp.bottomMargin + dockHeight + dp(4)
        indicator.layoutParams = ilp

        val blp = doneButton.layoutParams as FrameLayout.LayoutParams
        blp.topMargin = insetTop + dp(6)
        doneButton.layoutParams = blp

        for (p in pageViews) applyPagePadding(p)
        library.setInsets(insetTop, insetBottom)
    }

    private fun applyPagePadding(p: CellLayout) {
        val bottomReserve = insetBottom + dp(8) + dockHeight + dp(26)
        p.setPadding(dp(12), insetTop + dp(16), dp(12), bottomReserve)
    }

    private fun newPage(): CellLayout = CellLayout(this).also { applyPagePadding(it) }

    // ------------------------------------------------------------------ data → views

    private fun onAppsChanged() {
        val apps = AppRepo.apps
        if (apps.isEmpty()) return
        if (drag != null) finishDropNow()
        val installed = apps.map { it.key }.toHashSet()
        if (!store.loaded) store.createDefault(this, apps) else store.sync(installed, Prefs.get(this, Prefs.ADD_NEW_APPS))

        val iter = iconViews.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            val info = AppRepo.get(e.key)
            if (info == null) {
                e.value.setJiggle(false)
                (e.value.parent as? ViewGroup)?.removeView(e.value)
                iter.remove()
            } else if (e.value.app !== info) {
                e.value.bind(info)
            }
        }
        refreshViews(animate = false)
        library.setApps(apps, AppRepo.recents(this))
    }

    private fun iconFor(key: String, inDock: Boolean): AppIconView? {
        val app = AppRepo.get(key) ?: return null
        val v = iconViews.getOrPut(key) {
            AppIconView(this, app, true).also { it.callbacks = this }
        }
        if (v.app !== app) v.bind(app)
        v.showLabel = !inDock && showLabels
        v.setJiggle(jiggle)
        return v
    }

    private fun placeholderView(): View = placeholder ?: View(this).also { placeholder = it }

    private fun syncPageStructure() {
        val oldPageCount = pager.pageCount - 1
        val wasOnLibrary = oldPageCount >= 0 && pager.currentPage >= oldPageCount && pager.pageCount > 0
        while (pageViews.size < store.pages.size) pageViews.add(newPage())
        while (pageViews.size > store.pages.size) {
            val pv = pageViews.removeAt(pageViews.size - 1)
            pv.holdView = null
            pv.setOrder(emptyList(), false)
            (pv.parent as? ViewGroup)?.removeView(pv)
        }
        val wanted = ArrayList<View>(pageViews)
        wanted.add(library)
        var changed = false
        for (i in pager.childCount - 1 downTo 0) {
            if (pager.getChildAt(i) !in wanted) {
                pager.removeViewAt(i)
                changed = true
            }
        }
        for ((i, v) in wanted.withIndex()) {
            if (pager.getChildAt(i) !== v) {
                (v.parent as? ViewGroup)?.removeView(v)
                pager.addView(v, i)
                changed = true
            }
        }
        indicator.pageCount = pageViews.size
        if (changed) {
            if (wasOnLibrary) pager.setPage(pageViews.size, false)
            else pager.setPage(min(pager.currentPage, pageViews.size - 1), false)
        }
    }

    private fun refreshViews(animate: Boolean) {
        syncPageStructure()
        val d = drag
        for ((i, keys) in store.pages.withIndex()) {
            val list = keys.mapNotNull { iconFor(it, false) }.toMutableList<View>()
            val pv = pageViews[i]
            if (d != null && d.target === pv) list.add(d.targetIndex.coerceIn(0, list.size), placeholderView())
            pv.setOrder(list, animate)
        }
        val dockList = store.dock.mapNotNull { iconFor(it, true) }.toMutableList<View>()
        if (d != null && d.target === dock) dockList.add(d.targetIndex.coerceIn(0, dockList.size), placeholderView())
        dock.setOrder(dockList, animate)
    }

    // ------------------------------------------------------------------ pager

    override fun onPageScrolled(position: Float) {
        indicator.position = position
        // Slide the dock away while moving onto the App Library page (like iOS).
        val libIndex = pageViews.size
        val progress = (position - (libIndex - 1)).coerceIn(0f, 1f)
        val lp = dock.layoutParams as FrameLayout.LayoutParams
        dock.translationY = progress * (dockHeight + lp.bottomMargin + dp(10))
        indicator.alpha = 1f - progress
    }

    override fun onPageSettled(page: Int) {
        if (page != pageViews.size) library.scrollToTop()
    }

    override fun onEmptyTap() {
        if (jiggle) exitJiggle()
    }

    override fun onEmptyLongPress() {
        if (!jiggle && pager.currentPage < pageViews.size) {
            root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            enterJiggle()
        }
    }

    // ------------------------------------------------------------------ swipe down

    override fun swipeDownAllowed(): Boolean =
        !jiggle && drag == null && folder == null && pager.currentPage < pageViews.size

    override fun onSwipeDown(startX: Float, startY: Float) {
        val topRight = startX > root.width * 0.62f && startY < root.height * 0.22f
        if (topRight) {
            startActivity(Intent(this, ControlCenterActivity::class.java))
        } else {
            startActivity(Intent(this, SearchActivity::class.java).putExtra(SearchActivity.EXTRA_MODE, SearchActivity.MODE_SPOTLIGHT))
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    // ------------------------------------------------------------------ icons

    override fun isJiggling(): Boolean = jiggle

    override fun onIconClick(v: AppIconView) {
        AppRepo.launch(this, v.app, v)
    }

    override fun onIconLongPress(v: AppIconView, rawX: Float, rawY: Float): Boolean {
        if (!jiggle) enterJiggle()
        return startDrag(v, rawX, rawY)
    }

    override fun onIconDragStart(v: AppIconView, rawX: Float, rawY: Float): Boolean = startDrag(v, rawX, rawY)

    override fun onIconRemoveClick(v: AppIconView) {
        val app = v.app
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Remove “${app.label}”?")
            .setMessage("Removing from Home Screen will keep the app in your App Library.")
            .setPositiveButton("Remove from Home Screen") { _, _ -> removeFromHome(app.key) }
            .setNeutralButton("Delete App") { _, _ -> uninstall(app) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun removeFromHome(key: String) {
        store.remove(key)
        iconViews.remove(key)?.let {
            it.setJiggle(false)
            (it.parent as? ViewGroup)?.removeView(it)
        }
        refreshViews(animate = true)
        store.save()
    }

    private fun uninstall(app: AppInfo) {
        startSafely(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
    }

    private fun enterJiggle() {
        if (jiggle) return
        jiggle = true
        for (v in iconViews.values) v.setJiggle(true)
        doneButton.alpha = 0f
        doneButton.visibility = View.VISIBLE
        doneButton.animate().alpha(1f).setDuration(180).start()
    }

    private fun exitJiggle() {
        if (!jiggle || drag != null) return
        jiggle = false
        for (v in iconViews.values) v.setJiggle(false)
        doneButton.animate().alpha(0f).setDuration(150).withEndAction { doneButton.visibility = View.GONE }.start()
        val cur = pager.currentPage
        store.removeEmptyPages()
        refreshViews(animate = false)
        pager.setPage(min(cur, pageViews.size - 1), false)
        store.save()
    }

    // ------------------------------------------------------------------ drag & drop

    private class DragSession(
        val key: String,
        val view: AppIconView,
        val source: IconContainer,
        val floating: ImageView
    ) {
        var target: IconContainer? = null
        var targetIndex = 0
        var offsetX = 0f
        var offsetY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var edgeDir = 0
        var dropping = false
    }

    private var drag: DragSession? = null

    private fun startDrag(v: AppIconView, rawX: Float, rawY: Float): Boolean {
        if (drag != null) return false
        val source = v.parent as? IconContainer ?: return false
        val key = v.key
        val list: MutableList<String>
        val index: Int
        if (source === dock) {
            list = store.dock
            index = list.indexOf(key)
        } else {
            val pi = pageViews.indexOfFirst { it === source }
            if (pi < 0) return false
            list = store.pages[pi]
            index = list.indexOf(key)
        }
        if (index < 0) return false
        list.removeAt(index)

        v.iconScreenPos(tmpA)
        root.getLocationOnScreen(tmpB)
        val floating = ImageView(this).apply {
            setImageBitmap(v.app.icon)
            scaleType = ImageView.ScaleType.FIT_XY
            translationX = (tmpA[0] - tmpB[0]).toFloat()
            translationY = (tmpA[1] - tmpB[1]).toFloat()
            elevation = dpf(8)
        }
        root.addView(floating, FrameLayout.LayoutParams(iconSize, iconSize))
        floating.animate().scaleX(1.18f).scaleY(1.18f).setDuration(160).start()

        val d = DragSession(key, v, source, floating)
        d.offsetX = rawX - tmpA[0]
        d.offsetY = rawY - tmpA[1]
        d.lastRawX = rawX
        d.lastRawY = rawY
        d.target = source
        d.targetIndex = index
        source.holdView = v
        v.alpha = 0f
        drag = d
        refreshViews(animate = true)
        return true
    }

    override fun onIconDragMove(rawX: Float, rawY: Float) {
        val d = drag ?: return
        if (d.dropping) return
        d.lastRawX = rawX
        d.lastRawY = rawY
        root.getLocationOnScreen(tmpB)
        d.floating.translationX = rawX - d.offsetX - tmpB[0]
        d.floating.translationY = rawY - d.offsetY - tmpB[1]
        updateDropTarget(rawX, rawY)
        handleEdgeScroll(rawX)
    }

    private fun updateDropTarget(rawX: Float, rawY: Float) {
        val d = drag ?: return
        dock.getLocationOnScreen(tmpA)
        val overDock = rawY >= tmpA[1] - dp(10) && dock.translationY == 0f
        var target: IconContainer? = null
        var index = 0
        if (overDock && store.dock.size < dock.maxItems) {
            target = dock
            index = dock.slotIndexAt(rawX - tmpA[0], rawY - tmpA[1], store.dock.size)
        } else {
            val p = pager.currentPage
            if (p < pageViews.size) {
                pager.getLocationOnScreen(tmpA)
                target = pageViews[p]
                index = target.slotIndexAt(rawX - tmpA[0], rawY - tmpA[1], store.pages[p].size)
            }
        }
        if (target == null) return
        if (target !== d.target || index != d.targetIndex) {
            d.target = target
            d.targetIndex = index
            refreshViews(animate = true)
        }
    }

    private val edgeRunnable = object : Runnable {
        override fun run() {
            val d = drag ?: return
            if (d.dropping || d.edgeDir == 0) return
            val cur = pager.currentPage
            var next = cur + d.edgeDir
            if (d.edgeDir > 0 && next >= pageViews.size) {
                // Dragging past the last page creates a new empty page (iOS behaviour).
                if (cur >= pageViews.size || store.pages[cur].isEmpty()) return
                store.pages.add(mutableListOf())
                refreshViews(animate = false)
                next = pageViews.size - 1
            }
            if (next < 0 || next >= pageViews.size) return
            pager.setPage(next, true)
            root.postDelayed({ drag?.let { updateDropTarget(it.lastRawX, it.lastRawY) } }, 420)
            root.postDelayed(this, 1000)
        }
    }

    private fun handleEdgeScroll(rawX: Float) {
        val d = drag ?: return
        val edge = dp(26)
        val w = root.width
        val dir = when {
            rawX < edge -> -1
            rawX > w - edge -> 1
            else -> 0
        }
        if (dir != d.edgeDir) {
            root.removeCallbacks(edgeRunnable)
            d.edgeDir = dir
            if (dir != 0) root.postDelayed(edgeRunnable, 550)
        }
    }

    override fun onIconDragEnd(rawX: Float, rawY: Float, cancelled: Boolean) {
        val d = drag ?: return
        if (d.dropping) return
        d.dropping = true
        root.removeCallbacks(edgeRunnable)

        val ph = placeholder
        val inDock = d.target === dock
        if (ph != null && ph.parent != null && ph.width > 0) {
            ph.getLocationOnScreen(tmpA)
            root.getLocationOnScreen(tmpB)
            val tx = tmpA[0] - tmpB[0] + (ph.width - iconSize) / 2f
            val ty = tmpA[1] - tmpB[1] +
                AppIconView.iconTop(ph.height.toFloat(), !inDock && showLabels, iconSize.toFloat(), resources.displayMetrics.density)
            d.floating.animate().translationX(tx).translationY(ty).scaleX(1f).scaleY(1f)
                .setDuration(200).setInterpolator(DecelerateInterpolator(1.6f))
                .withEndAction { completeDrop(d) }.start()
        } else {
            d.floating.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(150)
                .withEndAction { completeDrop(d) }.start()
        }
    }

    /** Puts the dragged app back into the layout at the placeholder position. */
    private fun commitDrop(d: DragSession) {
        val target = d.target
        if (target === dock && store.dock.size < dock.maxItems) {
            store.dock.add(d.targetIndex.coerceIn(0, store.dock.size), d.key)
        } else {
            var pi = pageViews.indexOfFirst { it === target }
            if (pi < 0) pi = max(0, min(pager.currentPage, store.pages.size - 1))
            if (store.pages.isEmpty()) store.pages.add(mutableListOf())
            val page = store.pages[pi]
            page.add(d.targetIndex.coerceIn(0, page.size), d.key)
        }
        store.cascadeOverflow()
    }

    private fun completeDrop(d: DragSession) {
        if (drag !== d) return
        commitDrop(d)
        root.removeView(d.floating)
        d.source.holdView = null
        d.view.alpha = 1f
        drag = null
        refreshViews(animate = false)
        store.save()
    }

    /** Used when apps change mid-drag. */
    private fun finishDropNow() {
        val d = drag ?: return
        d.floating.animate().cancel()
        completeDrop(d)
    }

    // ------------------------------------------------------------------ App Library host

    override fun launchApp(app: AppInfo, from: View?) {
        AppRepo.launch(this, app, from)
    }

    override fun openFolder(title: String, apps: List<AppInfo>) {
        if (folder != null) return
        val f = FolderOverlay(this, title, apps,
            launch = { app, v -> AppRepo.launch(this, app, v) },
            longPress = { app -> libraryLongPress(app) },
            onClosed = {
                folder = null
                setHomeBlur(false)
            })
        folder = f
        root.addView(f, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setHomeBlur(true)
    }

    override fun openLibrarySearch() {
        startActivity(Intent(this, SearchActivity::class.java).putExtra(SearchActivity.EXTRA_MODE, SearchActivity.MODE_LIBRARY))
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun libraryLongPress(app: AppInfo) {
        val onHome = store.isOnHome(app.key)
        val items = if (onHome) arrayOf("Delete App") else arrayOf("Add to Home Screen", "Delete App")
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(app.label)
            .setItems(items) { _, which ->
                when (items[which]) {
                    "Add to Home Screen" -> {
                        store.addToHome(app.key)
                        refreshViews(animate = false)
                    }

                    "Delete App" -> uninstall(app)
                }
            }
            .show()
    }

    private fun setHomeBlur(on: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        val effect = if (on) RenderEffect.createBlurEffect(dpf(22), dpf(22), Shader.TileMode.CLAMP) else null
        pager.setRenderEffect(effect)
        dock.setRenderEffect(effect)
        indicator.setRenderEffect(effect)
    }
}

package com.nila.launcher.search

import android.app.Activity
import android.app.SearchManager
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import com.nila.launcher.R
import com.nila.launcher.core.AppInfo
import com.nila.launcher.core.AppRepo
import com.nila.launcher.core.Fonts
import com.nila.launcher.core.IconFactory
import com.nila.launcher.core.barInsets
import com.nila.launcher.core.blurBehind
import com.nila.launcher.core.bottomWithIme
import com.nila.launcher.core.dp
import com.nila.launcher.core.dpf
import com.nila.launcher.core.glyph
import com.nila.launcher.core.goEdgeToEdge
import com.nila.launcher.core.roundRect
import com.nila.launcher.core.startSafely
import com.nila.launcher.home.AppIconView
import com.nila.launcher.home.SimpleGrid
import com.nila.launcher.home.SimpleIconCallbacks

/**
 * Spotlight-style search (swipe down on Home) and the App Library A–Z list.
 */
class SearchActivity : Activity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_SPOTLIGHT = 0
        const val MODE_LIBRARY = 1
    }

    private var mode = MODE_SPOTLIGHT
    private lateinit var root: FrameLayout
    private lateinit var column: LinearLayout
    private lateinit var input: EditText
    private var results: LinearLayout? = null
    private var list: ListView? = null
    private val adapter = AppListAdapter()
    private var closing = false
    private val appsListener: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getIntExtra(EXTRA_MODE, MODE_SPOTLIGHT)

        root = FrameLayout(this)
        root.isClickable = true
        root.setOnClickListener { close() }

        column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(16), 0, dp(16), 0)
        root.addView(column, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        column.addView(buildSearchBar(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
            topMargin = dp(10)
            bottomMargin = dp(14)
        })

        if (mode == MODE_LIBRARY) {
            val lv = ListView(this).apply {
                adapter = this@SearchActivity.adapter
                divider = ColorDrawable(0x24FFFFFF)
                dividerHeight = 1
                isVerticalScrollBarEnabled = false
                selector = ColorDrawable(0x00000000)
                setOnItemClickListener { _, view, position, _ ->
                    launch(this@SearchActivity.adapter.items[position], view)
                }
            }
            list = lv
            column.addView(lv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
            val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            scroll.addView(r, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            results = r
            column.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        setContentView(root)
        goEdgeToEdge(lightBars = false)
        val blurred = blurBehind(28)
        root.setBackgroundColor(if (blurred) 0x66000000 else 0xE6141416.toInt())

        root.setOnApplyWindowInsetsListener { _, insets ->
            val b = insets.barInsets()
            root.setPadding(0, b[1], 0, insets.bottomWithIme())
            insets
        }

        AppRepo.addListener(appsListener)
        AppRepo.ensureLoaded(this)
        render()

        root.alpha = 0f
        root.animate().alpha(1f).setDuration(160).start()
        column.translationY = -dpf(36)
        column.animate().translationY(0f).setDuration(240).start()
    }

    override fun onResume() {
        super.onResume()
        input.requestFocus()
        input.postDelayed({
            getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 80)
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        AppRepo.removeListener(appsListener)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        close()
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    private fun close() {
        if (closing) return
        closing = true
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        root.animate().alpha(0f).setDuration(140).withEndAction { finish() }.start()
    }

    private fun buildSearchBar(): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL

        val field = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundRect(0x38FFFFFF, dpf(12))
            setPadding(dp(10), 0, dp(10), 0)
            isClickable = true
        }
        val icon = ImageView(this).apply {
            setImageDrawable(glyph(R.drawable.ic_search).also { it.setTint(0x99FFFFFF.toInt()) })
        }
        field.addView(icon, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })

        input = EditText(this).apply {
            background = null
            hint = if (mode == MODE_LIBRARY) "App Library" else "Search"
            setHintTextColor(0x99FFFFFF.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 17f
            typeface = Fonts.regular
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(0, 0, 0, 0)
            if (Build.VERSION.SDK_INT >= 29) {
                textCursorDrawable = GradientDrawable().apply {
                    setColor(0xFF0A84FF.toInt())
                    setSize(dp(2), dp(22))
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = render()
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    submit()
                    true
                } else false
            }
        }
        field.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        row.addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))

        val cancel = TextView(this).apply {
            text = "Cancel"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 17f
            typeface = Fonts.regular
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { close() }
        }
        row.addView(cancel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        return row
    }

    private fun query(): String = if (::input.isInitialized) input.text.toString().trim() else ""

    private fun matches(q: String): List<AppInfo> {
        val apps = AppRepo.apps
        if (q.isEmpty()) return apps
        val lower = q.lowercase()
        return apps.filter { it.label.lowercase().contains(lower) }
            .sortedBy { if (it.label.lowercase().startsWith(lower)) 0 else 1 }
    }

    private fun render() {
        if (!::input.isInitialized) return
        val q = query()
        if (mode == MODE_LIBRARY) {
            adapter.items = matches(q)
            adapter.notifyDataSetChanged()
            return
        }
        val r = results ?: return
        r.removeAllViews()
        if (q.isEmpty()) {
            val recent = AppRepo.recents(this).mapNotNull { AppRepo.get(it) }
            val fill = AppRepo.apps.filter { a -> recent.none { it.key == a.key } }
            val sugg = (recent + fill).take(8)
            if (sugg.isNotEmpty()) {
                r.addView(header("Suggestions"))
                r.addView(appGrid(sugg))
            }
        } else {
            val found = matches(q).take(12)
            if (found.isNotEmpty()) {
                r.addView(header("Apps"))
                r.addView(appGrid(found))
            }
            r.addView(header("Search the web"))
            r.addView(webRow(q))
        }
    }

    private fun header(text: String): View = TextView(this).apply {
        this.text = text
        setTextColor(0xCCFFFFFF.toInt())
        textSize = 15f
        typeface = Fonts.bold
        setPadding(dp(4), dp(10), dp(4), dp(6))
    }

    private fun appGrid(apps: List<AppInfo>): View {
        val size = IconFactory.iconSizePx(this)
        val grid = SimpleGrid(this, 4, size + dp(32))
        grid.background = roundRect(0x26FFFFFF, dpf(22))
        grid.setPadding(dp(4), dp(12), dp(4), dp(6))
        grid.isClickable = true
        val cb = SimpleIconCallbacks({ v -> launch(v.app, v) })
        for (a in apps) {
            val v = AppIconView(this, a, true)
            v.callbacks = cb
            grid.addView(v)
        }
        return grid
    }

    private fun webRow(q: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundRect(0x26FFFFFF, dpf(16))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            setOnClickListener { webSearch(q) }
        }
        val icon = ImageView(this).apply {
            setImageDrawable(glyph(R.drawable.ic_search).also { it.setTint(0xFFFFFFFF.toInt()) })
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        val label = TextView(this).apply {
            text = "Search “$q”"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f
            maxLines = 1
        }
        row.addView(label)
        return row
    }

    private fun submit() {
        val q = query()
        if (q.isEmpty()) return
        val first = matches(q).firstOrNull()
        if (first != null && mode == MODE_LIBRARY) launch(first, null)
        else if (first != null && first.label.lowercase().startsWith(q.lowercase())) launch(first, null)
        else webSearch(q)
    }

    private fun webSearch(q: String) {
        val ok = startSafely(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q))
        if (!ok) startSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
        finish()
    }

    private fun launch(app: AppInfo, from: View?) {
        AppRepo.launch(this, app, from)
        finish()
    }

    /** Rows for the App Library A–Z list. */
    private inner class AppListAdapter : BaseAdapter() {
        var items: List<AppInfo> = emptyList()

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = convertView as? LinearLayout ?: makeRow()
            val iv = row.getChildAt(0) as ImageView
            val tv = row.getChildAt(1) as TextView
            val app = items[position]
            iv.setImageBitmap(app.icon)
            tv.text = app.label
            return row
        }

        private fun makeRow(): LinearLayout {
            val row = LinearLayout(this@SearchActivity)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(4), dp(8), dp(4), dp(8))
            val iv = ImageView(this@SearchActivity)
            row.addView(iv, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(14) })
            val tv = TextView(this@SearchActivity).apply {
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 17f
                maxLines = 1
            }
            row.addView(tv)
            return row
        }
    }
}

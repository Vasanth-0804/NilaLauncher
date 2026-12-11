package com.nila.launcher.home

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Telephony
import com.nila.launcher.core.AppInfo
import org.json.JSONArray
import org.json.JSONObject

/** Saves which apps are on which Home Screen page and in the dock. */
class LayoutStore(ctx: Context) {
    companion object {
        const val PAGE_CAP = 24
    }

    private val sp = ctx.getSharedPreferences("home_layout", Context.MODE_PRIVATE)
    val pages = ArrayList<MutableList<String>>()
    val dock = ArrayList<String>()
    private val known = HashSet<String>()

    var loaded = false
        private set

    init {
        load()
    }

    private fun load() {
        val json = sp.getString("layout", null) ?: return
        try {
            val o = JSONObject(json)
            val pa = o.getJSONArray("pages")
            for (i in 0 until pa.length()) {
                val arr = pa.getJSONArray(i)
                pages.add(MutableList(arr.length()) { arr.getString(it) })
            }
            val da = o.getJSONArray("dock")
            for (i in 0 until da.length()) dock.add(da.getString(i))
            val ka = o.optJSONArray("known")
            if (ka != null) for (i in 0 until ka.length()) known.add(ka.getString(i))
            if (pages.isEmpty()) pages.add(mutableListOf())
            loaded = true
        } catch (e: Exception) {
            pages.clear()
            dock.clear()
            known.clear()
        }
    }

    fun save() {
        val o = JSONObject()
        val pa = JSONArray()
        for (p in pages) pa.put(JSONArray(p))
        o.put("pages", pa)
        o.put("dock", JSONArray(dock))
        o.put("known", JSONArray(known.toList()))
        sp.edit().putString("layout", o.toString()).apply()
    }

    fun reset() {
        pages.clear()
        dock.clear()
        known.clear()
        loaded = false
        sp.edit().remove("layout").apply()
    }

    /** First run: Phone, Messages, Browser, Camera in the dock; everything else on pages. */
    fun createDefault(ctx: Context, apps: List<AppInfo>) {
        pages.clear()
        dock.clear()
        known.clear()
        val pm = ctx.packageManager

        fun pkgFor(intent: Intent): String? = try {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName?.takeIf { it != "android" }
        } catch (e: Exception) {
            null
        }

        val wanted = listOf(
            pkgFor(Intent(Intent.ACTION_DIAL)),
            Telephony.Sms.getDefaultSmsPackage(ctx) ?: pkgFor(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))),
            pkgFor(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"))),
            pkgFor(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        )
        for (p in wanted) {
            if (p == null) continue
            val launchKey = try {
                pm.getLaunchIntentForPackage(p)?.component?.flattenToShortString()
            } catch (e: Exception) {
                null
            }
            val app = apps.firstOrNull { it.key == launchKey } ?: apps.firstOrNull { it.packageName == p } ?: continue
            if (app.key !in dock) dock.add(app.key)
        }
        val rest = apps.map { it.key }.filter { it !in dock }
        for (chunk in rest.chunked(PAGE_CAP)) pages.add(chunk.toMutableList())
        if (pages.isEmpty()) pages.add(mutableListOf())
        known.addAll(apps.map { it.key })
        loaded = true
        save()
    }

    /** Drops uninstalled apps and (optionally) adds newly installed ones to the last page. */
    fun sync(installed: Set<String>, addNew: Boolean) {
        if (pages.isEmpty()) pages.add(mutableListOf())
        for (p in pages) p.removeAll { it !in installed }
        dock.removeAll { it !in installed }
        val fresh = installed.filter { it !in known }.sorted()
        if (fresh.isNotEmpty() && addNew) {
            val onHome = HashSet<String>()
            for (p in pages) onHome.addAll(p)
            onHome.addAll(dock)
            for (k in fresh) {
                if (k in onHome) continue
                if (pages.last().size >= PAGE_CAP) pages.add(mutableListOf())
                pages.last().add(k)
            }
        }
        known.addAll(fresh)
        known.retainAll(installed)
        save()
    }

    fun isOnHome(key: String): Boolean = dock.contains(key) || pages.any { it.contains(key) }

    fun addToHome(key: String) {
        if (isOnHome(key)) return
        if (pages.isEmpty()) pages.add(mutableListOf())
        if (pages.last().size >= PAGE_CAP) pages.add(mutableListOf())
        pages.last().add(key)
        save()
    }

    fun remove(key: String) {
        for (p in pages) p.remove(key)
        dock.remove(key)
    }

    /** Pushes icons that don't fit on a page onto the next one (like iOS). */
    fun cascadeOverflow() {
        var i = 0
        while (i < pages.size) {
            val page = pages[i]
            while (page.size > PAGE_CAP) {
                val k = page.removeAt(page.size - 1)
                if (i + 1 >= pages.size) pages.add(mutableListOf())
                pages[i + 1].add(0, k)
            }
            i++
        }
    }

    fun removeEmptyPages() {
        pages.removeAll { it.isEmpty() }
        if (pages.isEmpty()) pages.add(mutableListOf())
    }
}

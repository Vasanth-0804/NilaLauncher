package com.nila.launcher.core

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.view.View
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class AppInfo(
    val key: String,
    val component: ComponentName,
    val user: UserHandle,
    val label: String,
    val category: String,
    val installTime: Long,
    val icon: Bitmap
) {
    val packageName: String get() = component.packageName
}

/** Loads every launchable app once, keeps it in memory and reloads when packages change. */
object AppRepo {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val iconCache = ConcurrentHashMap<String, Bitmap>()
    private val byKey = HashMap<String, AppInfo>()
    private var callbackRegistered = false
    private var loading = false

    @Volatile
    var apps: List<AppInfo> = emptyList()
        private set

    @Volatile
    var loaded = false
        private set

    fun addListener(l: () -> Unit) {
        listeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun get(key: String): AppInfo? = byKey[key]

    fun forPackage(pkg: String): AppInfo? = apps.firstOrNull { it.packageName == pkg }

    fun ensureLoaded(ctx: Context) {
        registerCallback(ctx)
        if (!loaded && !loading) reload(ctx)
    }

    fun reload(ctx: Context) {
        val app = ctx.applicationContext
        loading = true
        executor.execute {
            val list = try {
                loadApps(app)
            } catch (t: Throwable) {
                apps
            }
            main.post {
                loading = false
                apps = list
                byKey.clear()
                for (a in list) byKey[a.key] = a
                loaded = true
                for (l in listeners) l()
            }
        }
    }

    private fun loadApps(ctx: Context): List<AppInfo> {
        val la = ctx.getSystemService(LauncherApps::class.java) ?: return emptyList()
        val user = Process.myUserHandle()
        val size = IconFactory.iconSizePx(ctx)
        val out = ArrayList<AppInfo>()
        for (info in la.getActivityList(null, user)) {
            val cn = info.componentName
            val key = cn.flattenToShortString()
            val icon = iconCache[key] ?: IconFactory.render(info.getIcon(0), size).also { iconCache[key] = it }
            val label = info.label?.toString()?.takeIf { it.isNotBlank() } ?: cn.packageName
            out.add(
                AppInfo(
                    key = key,
                    component = cn,
                    user = user,
                    label = label,
                    category = Categories.of(info.applicationInfo, cn.packageName),
                    installTime = info.firstInstallTime,
                    icon = icon
                )
            )
        }
        out.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        return out
    }

    private fun registerCallback(ctx: Context) {
        if (callbackRegistered) return
        callbackRegistered = true
        val app = ctx.applicationContext
        val la = app.getSystemService(LauncherApps::class.java) ?: return
        la.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String, user: UserHandle) = changed(app, packageName)
            override fun onPackageAdded(packageName: String, user: UserHandle) = changed(app, packageName)
            override fun onPackageChanged(packageName: String, user: UserHandle) = changed(app, packageName)
            override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
                changed(app, null)

            override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
                changed(app, null)
        }, main)
    }

    private fun changed(ctx: Context, pkg: String?) {
        if (pkg != null) {
            val prefix = "$pkg/"
            iconCache.keys.removeIf { it.startsWith(prefix) }
        }
        reload(ctx)
    }

    // ---------- recents (for "Suggestions") ----------

    fun recents(ctx: Context): List<String> =
        (Prefs.sp(ctx).getString(Prefs.RECENTS, "") ?: "").split('|').filter { it.isNotEmpty() }

    private fun noteLaunch(ctx: Context, key: String) {
        val list = recents(ctx).toMutableList()
        list.remove(key)
        list.add(0, key)
        Prefs.sp(ctx).edit().putString(Prefs.RECENTS, list.take(16).joinToString("|")).apply()
    }

    /** Opens an app with the iOS-style "zoom out of the icon" animation. */
    fun launch(ctx: Context, app: AppInfo, from: View?) {
        val la = ctx.getSystemService(LauncherApps::class.java) ?: return
        var bounds: Rect? = null
        var opts: Bundle? = null
        if (from != null && from.width > 0) {
            val loc = IntArray(2)
            from.getLocationOnScreen(loc)
            bounds = Rect(loc[0], loc[1], loc[0] + from.width, loc[1] + from.height)
            opts = ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.width, from.height).toBundle()
        }
        try {
            la.startMainActivity(app.component, app.user, bounds, opts)
            noteLaunch(ctx, app.key)
        } catch (e: Exception) {
            ctx.toast("Can't open ${app.label}")
        }
    }
}

/** App Library folders, like iOS. */
object Categories {
    const val SUGGESTIONS = "Suggestions"
    const val RECENTLY_ADDED = "Recently Added"
    const val SOCIAL = "Social"
    const val ENTERTAINMENT = "Entertainment"
    const val GAMES = "Games"
    const val CREATIVITY = "Creativity"
    const val INFO = "Information & Reading"
    const val TRAVEL = "Travel"
    const val PRODUCTIVITY = "Productivity & Finance"
    const val SHOPPING = "Shopping & Food"
    const val UTILITIES = "Utilities"
    const val OTHER = "Other"

    private val rules: List<Pair<String, List<String>>> = listOf(
        SOCIAL to listOf(
            "whatsapp", "instagram", "facebook", "telegram", "snapchat", "twitter", "linkedin",
            "messenger", "discord", "sharechat", "threads", "signal", "reddit", "pinterest", "truecaller"
        ),
        ENTERTAINMENT to listOf(
            "youtube", "netflix", "hotstar", "primevideo", "spotify", "music", "gaana", "saavn",
            "wynk", "zee5", "sonyliv", "jiocinema", "mxplayer", "video", "podcast", "sunnxt"
        ),
        PRODUCTIVITY to listOf(
            "paytm", "phonepe", "nbu.paisa", "bank", "sbi", "hdfc", "icici", "axis", "kotak", "upi",
            "zerodha", "groww", "finance", "wallet", "salesforce", "slack", "teams", "outlook", "gm",
            "docs", "sheets", "drive", "office", "zoho", "notion", "calendar", "keep", "meet", "zoom",
            "email", "mail", "skype"
        ),
        SHOPPING to listOf(
            "amazon", "flipkart", "myntra", "meesho", "swiggy", "zomato", "blinkit", "zepto",
            "bigbasket", "ajio", "nykaa", "dunzo", "jiomart"
        ),
        CREATIVITY to listOf("camera", "gallery", "photo", "snapseed", "lightroom", "picsart", "canva", "editor"),
        TRAVEL to listOf(
            "maps", "uber", "olacabs", "rapido", "irctc", "makemytrip", "redbus", "goibibo",
            "airbnb", "booking", "indigo", "cleartrip"
        ),
        INFO to listOf("news", "inshorts", "dailyhunt", "kindle", "books", "wikipedia", "weather", "quora"),
        UTILITIES to listOf(
            "settings", "clock", "calculator", "files", "myfiles", "contacts", "dialer", "phone",
            "messag", "mms", "browser", "chrome", "sbrowser", "notes", "voicenote", "recorder",
            "compass", "scanner", "authenticator", "vpn", "launcher", "smartthings", "vending",
            "samsung", "sec", "nila"
        )
    )

    fun of(ai: ApplicationInfo?, pkg: String): String {
        when (ai?.category ?: ApplicationInfo.CATEGORY_UNDEFINED) {
            ApplicationInfo.CATEGORY_GAME -> return GAMES
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> return ENTERTAINMENT
            ApplicationInfo.CATEGORY_IMAGE -> return CREATIVITY
            ApplicationInfo.CATEGORY_SOCIAL -> return SOCIAL
            ApplicationInfo.CATEGORY_NEWS -> return INFO
            ApplicationInfo.CATEGORY_MAPS -> return TRAVEL
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> return PRODUCTIVITY
        }
        val p = pkg.lowercase()
        val segments = p.split('.')
        for ((name, keys) in rules) {
            for (k in keys) {
                val hit = if (k.contains('.')) p.contains(k) else segments.any { it.startsWith(k) }
                if (hit) return name
            }
        }
        if (ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) return UTILITIES
        return OTHER
    }
}

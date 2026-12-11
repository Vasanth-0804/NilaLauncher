package com.nila.launcher.core

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val FILE = "nila_settings"

    const val ISLAND_ENABLED = "island_enabled"
    const val ISLAND_IDLE = "island_idle"
    const val ISLAND_NOTIFS = "island_notifs"
    const val ISLAND_CALLS = "island_calls"
    const val ISLAND_HIDE_FULLSCREEN = "island_hide_fullscreen"
    const val CC_HANDLE = "cc_handle"
    const val ADD_NEW_APPS = "add_new_apps"
    const val SHOW_LABELS = "show_labels"

    /** Set by Settings, consumed by the Home screen. */
    const val RESET_LAYOUT = "reset_layout"
    const val RECENTS = "recents"

    private val defaults = mapOf(
        ISLAND_ENABLED to true,
        ISLAND_IDLE to true,
        ISLAND_NOTIFS to false,
        ISLAND_CALLS to true,
        ISLAND_HIDE_FULLSCREEN to true,
        CC_HANDLE to true,
        ADD_NEW_APPS to true,
        SHOW_LABELS to true,
        RESET_LAYOUT to false
    )

    fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(ctx: Context, key: String): Boolean = sp(ctx).getBoolean(key, defaults[key] ?: false)

    fun set(ctx: Context, key: String, value: Boolean) {
        sp(ctx).edit().putBoolean(key, value).apply()
    }
}

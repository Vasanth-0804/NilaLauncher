package com.nila.launcher.island

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.nila.launcher.core.AppRepo
import com.nila.launcher.core.IconFactory
import com.nila.launcher.core.Prefs

/**
 * Notification access: gives the Island the current music session, phone calls and (optionally)
 * new notifications. Nothing is stored or sent anywhere.
 */
class NotifService : NotificationListenerService() {

    companion object {
        fun isGranted(ctx: Context): Boolean = try {
            ctx.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(ComponentName(ctx, NotifService::class.java)) == true
        } catch (e: Exception) {
            false
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var msm: MediaSessionManager? = null
    private var current: MediaController? = null
    private val lastShown = HashMap<String, Long>()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            refreshSessions()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publish()
        }

        override fun onSessionDestroyed() {
            current = null
            refreshSessions()
        }
    }

    private fun me() = ComponentName(this, NotifService::class.java)

    override fun onListenerConnected() {
        super.onListenerConnected()
        AppRepo.ensureLoaded(this)
        val m = getSystemService(MediaSessionManager::class.java)
        msm = m
        try {
            m?.addOnActiveSessionsChangedListener(sessionsListener, me(), main)
        } catch (e: SecurityException) {
        }
        refreshSessions()
        try {
            activeNotifications?.forEach { handleCall(it) }
        } catch (e: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        try {
            msm?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (e: Exception) {
        }
        current?.unregisterCallback(controllerCallback)
        current = null
        IslandHub.setMedia(null)
        IslandHub.setCall(null)
        super.onListenerDisconnected()
    }

    private fun refreshSessions() {
        val list = try {
            msm?.getActiveSessions(me())
        } catch (e: SecurityException) {
            null
        }
        pick(list)
    }

    private fun pick(list: List<MediaController>?) {
        val best = list?.firstOrNull { MediaHelper.isPlaying(it) } ?: list?.firstOrNull()
        if (best?.sessionToken != current?.sessionToken) {
            current?.unregisterCallback(controllerCallback)
            current = best
            best?.registerCallback(controllerCallback, main)
        }
        publish()
    }

    private fun publish() {
        val c = current
        if (c == null) {
            IslandHub.setMedia(null)
            return
        }
        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md?.description?.title?.toString() ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md?.description?.subtitle?.toString() ?: ""
        val art: Bitmap? = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val playing = MediaHelper.isPlaying(c)
        if (title.isBlank() && !playing) {
            IslandHub.setMedia(null)
            return
        }
        val prev = IslandHub.media
        val accent = if (prev != null && prev.art === art) prev.accent else IslandHub.accentOf(art)
        IslandHub.setMedia(IslandHub.Media(c, title, artist, art, playing, accent, c.packageName))
    }

    // ---------------------------------------------------------------- notifications

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        if (handleCall(sbn)) return
        if (!Prefs.get(this, Prefs.ISLAND_NOTIFS)) return

        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (sbn.isOngoing) return
        val template = n.extras?.getString(Notification.EXTRA_TEMPLATE) ?: ""
        if (template.contains("MediaStyle")) return

        val ranking = Ranking()
        if (currentRanking?.getRanking(sbn.key, ranking) == true &&
            ranking.importance < NotificationManager.IMPORTANCE_DEFAULT
        ) return

        val now = SystemClock.uptimeMillis()
        val last = lastShown[sbn.key]
        if (last != null && now - last < 8000) return
        if (lastShown.size > 200) lastShown.clear()
        lastShown[sbn.key] = now

        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return

        IslandHub.postNotification(
            IslandHub.Notif(sbn.key, sbn.packageName, title, text, iconFor(sbn.packageName), n.contentIntent)
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (IslandHub.call?.key == sbn.key) IslandHub.setCall(null)
    }

    private fun iconFor(pkg: String): Bitmap? {
        AppRepo.forPackage(pkg)?.let { return it.icon }
        return try {
            IconFactory.render(packageManager.getApplicationIcon(pkg), IconFactory.iconSizePx(this))
        } catch (e: Exception) {
            null
        }
    }

    /** Returns true if this was a call notification (handled or deliberately ignored). */
    private fun handleCall(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification ?: return false
        if (n.category != Notification.CATEGORY_CALL) return false
        if (!Prefs.get(this, Prefs.ISLAND_CALLS)) return true
        val ex = n.extras ?: Bundle()
        val name = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: "Call"
        val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val answer = findAction(n, ex, "android.answerIntent", listOf("answer", "accept"))
        val decline = findAction(n, ex, "android.declineIntent", listOf("decline", "reject"))
            ?: findAction(n, ex, "android.hangUpIntent", listOf("hang up", "end call", "end"))
        val incoming = answer != null && !chrono
        val start = if (chrono) n.`when` else System.currentTimeMillis()
        IslandHub.setCall(IslandHub.Call(sbn.key, name, incoming, start, n.contentIntent, answer, decline))
        return true
    }

    private fun findAction(n: Notification, ex: Bundle, extraKey: String, words: List<String>): PendingIntent? {
        @Suppress("DEPRECATION")
        val fromExtra = ex.getParcelable<Parcelable>(extraKey) as? PendingIntent
        if (fromExtra != null) return fromExtra
        val actions = n.actions ?: return null
        for (a in actions) {
            val t = a.title?.toString()?.lowercase() ?: continue
            if (words.any { t.contains(it) }) return a.actionIntent
        }
        return null
    }
}

package com.nila.launcher.island

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.view.KeyEvent
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.max

/** Shared live state between the notification listener, the Island and Control Center. */
object IslandHub {

    class Media(
        val controller: MediaController,
        val title: String,
        val artist: String,
        val art: Bitmap?,
        val playing: Boolean,
        val accent: Int,
        val pkg: String
    )

    class Call(
        val key: String,
        val name: String,
        val incoming: Boolean,
        val startTime: Long,
        val contentIntent: PendingIntent?,
        val answer: PendingIntent?,
        val decline: PendingIntent?
    )

    class Notif(
        val key: String,
        val pkg: String,
        val title: String,
        val text: String,
        val icon: Bitmap?,
        val intent: PendingIntent?
    )

    interface Listener {
        fun onMediaChanged(m: Media?)
        fun onCallChanged(c: Call?)
        fun onNotification(n: Notif)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    var media: Media? = null
        private set
    var call: Call? = null
        private set

    fun add(l: Listener) {
        listeners.add(l)
    }

    fun remove(l: Listener) {
        listeners.remove(l)
    }

    fun setMedia(m: Media?) {
        media = m
        for (l in listeners) l.onMediaChanged(m)
    }

    fun setCall(c: Call?) {
        call = c
        for (l in listeners) l.onCallChanged(c)
    }

    fun postNotification(n: Notif) {
        for (l in listeners) l.onNotification(n)
    }

    /** A bright colour from album art, used for the Island's sound bars. */
    fun accentOf(bmp: Bitmap?): Int {
        if (bmp == null) return 0xFF30D158.toInt()
        return try {
            val small = Bitmap.createScaledBitmap(bmp, 8, 8, true)
            var best = 0xFF30D158.toInt()
            var bestScore = -1f
            val hsv = FloatArray(3)
            for (y in 0 until 8) for (x in 0 until 8) {
                val c = small.getPixel(x, y)
                Color.colorToHSV(c, hsv)
                val score = hsv[1] * hsv[2]
                if (score > bestScore) {
                    bestScore = score
                    best = c
                }
            }
            Color.colorToHSV(best, hsv)
            hsv[2] = max(hsv[2], 0.85f)
            if (hsv[1] < 0.2f) Color.WHITE else Color.HSVToColor(hsv)
        } catch (e: Exception) {
            0xFF30D158.toInt()
        }
    }
}

object MediaHelper {
    fun controller(ctx: Context): MediaController? {
        IslandHub.media?.let { return it.controller }
        if (!NotifService.isGranted(ctx)) return null
        return try {
            val msm = ctx.getSystemService(MediaSessionManager::class.java) ?: return null
            val list = msm.getActiveSessions(ComponentName(ctx, NotifService::class.java))
            list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        } catch (e: SecurityException) {
            null
        }
    }

    fun isPlaying(c: MediaController?): Boolean {
        val s = c?.playbackState?.state ?: return false
        return s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
    }

    /** Works even without notification access: sends a media key to whatever is playing. */
    fun mediaKey(ctx: Context, code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}

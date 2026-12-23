package com.halolyrics.app

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.session.MediaSessionManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log

/**
 * Notification access is the only way to see other apps' media sessions. The system keeps this service running and
 * starts it again if it is killed, with no app window needed. So it also owns the floating window and opens the
 * lock-screen view. It never looks at notifications.
 */
class MediaListener : NotificationListenerService() {
    private var overlay: Overlay? = null
    private var connected = false
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { Playback.setControllers(it.orEmpty()) }
    private val onChange: () -> Unit = { overlay?.sync() }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_ON) Playback.woke()
            overlay?.sync()
            // Android gives apps no say over the power button. So open as the screen goes off, to be there already when
            // the phone wakes, and try again on wake in case the music started while the screen was off.
            val wanted = i.action == Intent.ACTION_SCREEN_OFF || i.action == Intent.ACTION_SCREEN_ON
            if (wanted && Prefs.lockScreen && Playback.playing && Settings.canDrawOverlays(c)) {
                runCatching {
                    startActivity(Intent(c, LockActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                }.onFailure { Log.w("Halo", "Lock-screen view was blocked", it) }
            }
        }
    }

    override fun onListenerConnected() {
        if (connected) return
        connected = true
        running = true
        val me = ComponentName(this, MediaListener::class.java)
        sessions.addOnActiveSessionsChangedListener(onSessions, me)
        overlay = Overlay(this)
        Playback.listen(onChange)
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        Playback.setControllers(sessions.getActiveSessions(me))
    }

    /** The system can drop the connection, for example during an update. Ask for it back. */
    override fun onListenerDisconnected() {
        stop()
        requestRebind(ComponentName(this, MediaListener::class.java))
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private fun stop() {
        if (!connected) return
        connected = false
        running = false
        sessions.removeOnActiveSessionsChangedListener(onSessions)
        unregisterReceiver(screen)
        Playback.unlisten(onChange)
        overlay?.hide()
        overlay = null
        Playback.setControllers(emptyList())
    }

    companion object {
        var running = false; private set

        /** Bring the service back if access is on but it isn't running. */
        fun wake(c: Context) {
            if (!running && allowed(c)) requestRebind(ComponentName(c, MediaListener::class.java))
        }

        fun allowed(c: Context): Boolean =
            Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
                .split(":").any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }

        fun locked(c: Context) = c.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    }
}

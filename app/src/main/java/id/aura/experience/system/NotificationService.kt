package id.aura.experience.system

import android.app.Notification
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap

class NotificationService : NotificationListenerService() {
    private var sessions: MediaSessionManager? = null
    private var controller: MediaController? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it.orEmpty()) }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publish()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publish()
        }

        override fun onSessionDestroyed() {
            controller = null
            SystemHub.media.value = null
        }
    }

    override fun onListenerConnected() {
        val component = ComponentName(this, NotificationService::class.java)
        runCatching {
            val manager = getSystemService(MediaSessionManager::class.java)
            manager.addOnActiveSessionsChangedListener(sessionsListener, component)
            sessions = manager
            pick(manager.getActiveSessions(component))
        }
        runCatching {
            SystemHub.notices.value = activeNotifications.mapNotNull { convert(it) }.sortedByDescending { it.time }
        }
    }

    override fun onListenerDisconnected() {
        sessions?.removeOnActiveSessionsChangedListener(sessionsListener)
        controller?.unregisterCallback(callback)
        controller = null
        SystemHub.media.value = null
        SystemHub.notices.value = emptyList()
    }

    private fun pick(list: List<MediaController>) {
        controller?.unregisterCallback(callback)
        controller = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull()
        controller?.registerCallback(callback)
        publish()
    }

    private fun publish() {
        val current = controller
        val metadata = current?.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        SystemHub.media.value = if (current == null || metadata == null || title == null) {
            null
        } else {
            NowPlaying(
                title = title,
                artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
                art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART),
                playing = current.playbackState?.state == PlaybackState.STATE_PLAYING,
                controller = current,
            )
        }
    }

    private fun convert(sbn: StatusBarNotification): Notice? {
        val notification = sbn.notification
        val call = notification.category == Notification.CATEGORY_CALL
        if (sbn.packageName == packageName) return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        if (!call && notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return null
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return null
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName)
        val icon = runCatching { packageManager.getApplicationIcon(sbn.packageName).toBitmap(96, 96) }.getOrNull()
        val actions = notification.actions?.mapNotNull { action ->
            action.actionIntent?.let { action.title.toString() to it }
        }.orEmpty()
        return Notice(
            key = sbn.key,
            pkg = sbn.packageName,
            app = label,
            title = title,
            text = text,
            icon = icon,
            open = notification.contentIntent,
            actions = actions,
            isCall = call,
            secret = notification.visibility == Notification.VISIBILITY_SECRET,
            time = sbn.postTime,
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val notice = convert(sbn) ?: return
        val old = SystemHub.notices.value.firstOrNull { it.key == notice.key }
        SystemHub.notices.value = listOf(notice) + SystemHub.notices.value.filter { it.key != notice.key }
        if (old == null || old.title != notice.title || old.text != notice.text) SystemHub.posted.tryEmit(notice)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        SystemHub.notices.value = SystemHub.notices.value.filter { it.key != sbn.key }
    }
}

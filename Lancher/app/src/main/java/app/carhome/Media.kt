package app.carhome

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow

data class Song(val title: String, val artist: String, val playing: Boolean)

/**
 * Android only lets apps see what others are playing with notification access.
 * This service never reads notifications; it just holds that permission.
 */
class MediaAccess : NotificationListenerService() {
    private val manager by lazy { getSystemService(MediaSessionManager::class.java) }
    private val me by lazy { ComponentName(this, MediaAccess::class.java) }
    private var current: MediaController? = null

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val changes = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
    }

    override fun onListenerConnected() {
        manager.addOnActiveSessionsChangedListener(sessions, me)
        follow(manager.getActiveSessions(me))
    }

    override fun onListenerDisconnected() {
        manager.removeOnActiveSessionsChangedListener(sessions)
        follow(emptyList())
    }

    private fun follow(all: List<MediaController>) {
        current?.unregisterCallback(changes)
        current = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: all.firstOrNull()
        current?.registerCallback(changes)
        publish()
    }

    private fun publish() {
        song.value = current?.let {
            val m = it.metadata
            Song(
                m?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                m?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
                it.playbackState?.state == PlaybackState.STATE_PLAYING,
            )
        }
    }

    companion object {
        val song = MutableStateFlow<Song?>(null)

        fun allowed(c: Context) = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners")
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }

        /** Media keys reach the active player even without notification access. */
        fun press(c: Context, key: Int) {
            val audio = c.getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
    }
}

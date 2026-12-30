package app.carhome

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow

data class Song(val title: String, val artist: String, val playing: Boolean, val art: Bitmap? = null)

/**
 * Android only lets apps see what others are playing with notification access.
 * This service never reads notifications; it just holds that permission.
 */
class MediaAccess : NotificationListenerService() {
    private val manager by lazy { getSystemService(MediaSessionManager::class.java) }
    private val me by lazy { ComponentName(this, MediaAccess::class.java) }
    private var all = emptyList<MediaController>()

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val changes = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onSessionDestroyed() = publish()
    }

    override fun onListenerConnected() {
        manager.addOnActiveSessionsChangedListener(sessions, me)
        follow(manager.getActiveSessions(me))
    }

    override fun onListenerDisconnected() {
        manager.removeOnActiveSessionsChangedListener(sessions)
        follow(emptyList())
    }

    private fun follow(now: List<MediaController>) {
        all.forEach { it.unregisterCallback(changes) }
        // This app's own session only repeats the phone's song, without its title
        all = now.filter { it.packageName != packageName }
        // All of them: music over Bluetooth starts on a session that was there, silent, long before
        all.forEach { it.registerCallback(changes) }
        publish()
    }

    private fun publish() {
        current = whoPlays(current, all, { a, b -> a.sessionToken == b.sessionToken }) { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        song.value = current?.let {
            val m = it.metadata
            Song(
                m?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                m?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
                it.playbackState?.state == PlaybackState.STATE_PLAYING,
                m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART),
            )
        }
    }

    companion object {
        val song = MutableStateFlow<Song?>(null)

        /** The player whose song is shown. */
        private var current: MediaController? = null

        /** The phone's song while one is connected, otherwise what plays on the box itself. */
        @Composable
        fun nowPlaying(): Song? {
            val phone by Phone.song.collectAsState()
            val here by song.collectAsState()
            return (phone ?: here)?.takeIf { it.playing || it.title.isNotEmpty() }
        }

        fun allowed(c: Context) = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners")
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == c.packageName }

        /** Media keys reach the active player even without notification access. */
        fun press(c: Context, key: Int) {
            if (Launch.receiver?.key(key) == true) return
            // To the player on show, such as the phone's music over Bluetooth, and not to the one Android used last
            if (current?.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, key)) == true) {
                current?.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                return
            }
            val audio = c.getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
    }
}

/** The one of [all] to show: the one shown [now] while it plays, else one that does, else the one shown before. */
fun <T> whoPlays(now: T?, all: List<T>, same: (T, T) -> Boolean, plays: (T) -> Boolean): T? {
    val still = now?.let { n -> all.firstOrNull { same(it, n) } }
    return still?.takeIf(plays) ?: all.firstOrNull(plays) ?: still ?: all.firstOrNull()
}

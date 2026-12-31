package com.mastercompanion.service

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.mastercompanion.data.spotify.SongReport
import com.mastercompanion.data.spotify.SongSource
import com.mastercompanion.data.spotify.SpotifyRepository
import com.mastercompanion.di.AppScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Empty on purpose. Android only shows an app the players of other apps if it has a notification listener
 * that the user allowed. Being allowed is enough, so it disconnects at once: the app never gets a
 * notification, and Android doesn't keep it in memory for this.
 */
@AndroidEntryPoint
class PhoneSongsService : NotificationListenerService() {
    @Inject lateinit var songs: PhoneSongs

    override fun onListenerConnected() {
        songs.recheck()
        requestUnbind()
    }
}

/** Follows Spotify on this phone through Android's media sessions. Runs on the main thread, except for storing pictures. */
@Singleton
class PhoneSongs @Inject constructor(
    @ApplicationContext private val context: Context,
    private val spotify: SpotifyRepository,
    @AppScope private val scope: CoroutineScope,
) {
    private val component = ComponentName(context, PhoneSongsService::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var enabled = false
    private var listening = false
    private var player: MediaController? = null
    /** The song whose picture was stored last, and where. */
    private var cover: Pair<String, String?>? = null

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { attach(it.orEmpty()) }
    private val playerChanged = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = report()
        override fun onPlaybackStateChanged(state: PlaybackState?) = report()
        override fun onSessionDestroyed() = attach(emptyList())
    }

    fun isAllowed() = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    fun setEnabled(on: Boolean) {
        enabled = on
        recheck()
    }

    /** The permission can come and go in Android's settings at any time. */
    fun recheck() {
        main.post {
            val wanted = enabled && isAllowed()
            if (wanted == listening) return@post
            try {
                if (wanted) {
                    sessions.addOnActiveSessionsChangedListener(sessionsChanged, component, main)
                    listening = true
                    attach(sessions.getActiveSessions(component))
                } else {
                    sessions.removeOnActiveSessionsChangedListener(sessionsChanged)
                    listening = false
                    attach(emptyList())
                }
            } catch (_: SecurityException) {
                listening = false // Taken away in the meantime.
                attach(emptyList())
            }
        }
    }

    private fun attach(active: List<MediaController>) {
        val next = active.firstOrNull { it.packageName == SPOTIFY }
        if (next?.sessionToken == player?.sessionToken && next != null) return
        player?.unregisterCallback(playerChanged)
        player = next
        if (next == null) spotify.gone(SongSource.PHONE) else {
            next.registerCallback(playerChanged, main)
            report()
        }
    }

    private fun report() {
        val p = player ?: return
        val metadata = p.metadata
        val song = metadata?.let { reportOf(it, p.playbackState) } ?: return spotify.gone(SongSource.PHONE)
        val name = "${song.title}|${song.artist}|${song.album}"
        spotify.heard(if (song.artUrl == null && cover?.first == name) song.copy(artUrl = cover?.second) else song)
        if (song.artUrl != null || cover?.first == name) return
        // Spotify usually gives a web address for the cover. If it doesn't, its picture is stored once per song.
        val picture = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: return
        cover = name to null
        scope.launch(Dispatchers.IO) {
            val url = saveCover(picture, name) ?: return@launch
            main.post { if (cover?.first == name) { cover = name to url; report() } }
        }
    }

    private fun saveCover(picture: Bitmap, song: String): String? = try {
        val file = File(File(context.cacheDir, "covers").apply { mkdirs() }, "phone-" + Integer.toHexString(song.hashCode()))
        if (!file.exists()) {
            file.parentFile!!.listFiles { f -> f.name.startsWith("phone-") }.orEmpty().sortedByDescending { it.lastModified() }.drop(5).forEach { it.delete() }
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
        Uri.fromFile(file).toString()
    } catch (_: IOException) {
        null
    }

    companion object {
        private const val SPOTIFY = "com.spotify.music"

        /** Null while Spotify has no song loaded. */
        internal fun reportOf(m: MediaMetadata, state: PlaybackState?): SongReport? {
            val title = m.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty().ifEmpty { return null }
            val artist = (m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty().trim()
            val album = m.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty().trim()
            val web = listOf(MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                .firstNotNullOfOrNull { key -> m.getString(key)?.takeIf { it.startsWith("https://") } }
            return SongReport(
                SongSource.PHONE, title, artist, album,
                durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
                positionMs = (state?.position ?: 0).coerceAtLeast(0),
                // The state also says when it was true, on the same clock.
                atElapsedMs = state?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
                playing = state?.state == PlaybackState.STATE_PLAYING,
                uri = m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf { it.startsWith("spotify:track:") || it.startsWith("spotify:episode:") }.orEmpty(),
                artUrl = web,
            )
        }
    }
}

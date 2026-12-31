package com.mastercompanion.server

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import com.mastercompanion.data.spotify.RepeatMode
import com.mastercompanion.data.spotify.SongReport
import com.mastercompanion.data.spotify.SongSource
import com.mastercompanion.data.spotify.SpotifyRepository
import com.mastercompanion.di.AppJson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** What pc/nowplaying/now_playing.ps1 sends. [closed] means that Spotify isn't open on the PC. */
@Serializable
data class NowPlayingRequest(
    val closed: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val playing: Boolean = false,
    val shuffle: Boolean? = null,
    val repeat: String? = null,
)

@Serializable data class CoverRequest(val title: String = "", val artist: String = "", val image: String = "")

/**
 * [cover] is true when the phone has no picture for this song and would like the PC's. [watched] is false while
 * the app isn't on screen, so that the PC can leave the phone alone for longer.
 */
@Serializable data class NowPlayingResult(val status: String, val message: String, val cover: Boolean = false, val watched: Boolean = true)

/** Songs told by the PC over the bridge. Nothing in them is trusted: they end up on screen and on disk. */
@Singleton
class NowPlaying @Inject constructor(
    @ApplicationContext private val context: Context,
    private val spotify: SpotifyRepository,
) {
    private var last: SongReport? = null

    @Synchronized
    fun song(body: String): NowPlayingResult {
        val r = parse<NowPlayingRequest>(body) ?: return refused("The body must be a song, like {\"title\":\"…\",\"artist\":\"…\",\"playing\":true}.")
        if (r.closed) {
            last = null
            spotify.gone(SongSource.PC)
            return NowPlayingResult("ok", "Nothing playing")
        }
        val title = clean(r.title) ?: return refused("The title must have 1 to $LONGEST characters.")
        val artist = if (r.artist.isBlank()) "" else clean(r.artist) ?: return refused("The artist is too long.")
        val album = if (r.album.isBlank()) "" else clean(r.album) ?: return refused("The album is too long.")
        if (r.durationMs !in 0..DAY || r.positionMs !in 0..DAY) return refused("Times are in milliseconds, from 0 to one day.")
        val repeat = r.repeat?.let { name -> REPEAT[name] ?: return refused("Repeat is off, all or one.") }
        val report = SongReport(
            SongSource.PC, title, artist, album, r.durationMs, r.positionMs, SystemClock.elapsedRealtime(), r.playing, r.shuffle, repeat,
        ).let { new -> new.copy(artUrl = last?.takeIf(new::sameSong)?.artUrl) }
        last = report
        spotify.heard(report)
        val shown = spotify.playback.value.track
        return NowPlayingResult("ok", "Got it", watched = spotify.visible.value, cover = report.artUrl == null && shown != null && shown.artUrl == null && report.isAbout(shown))
    }

    @Synchronized
    fun cover(body: String): NowPlayingResult {
        val r = parse<CoverRequest>(body) ?: return refused("The body must have a title, an artist and an image.")
        val report = last?.takeIf { it.title == clean(r.title) && it.artist == clean(r.artist).orEmpty() }
            ?: return NowPlayingResult("ok", "Too late, another song is playing.")
        val bytes = try {
            Base64.decode(r.image, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return refused("The image must be Base64.")
        }
        // Reads only the header, so a small file that unpacks to a huge picture is refused before it does.
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outMimeType !in TYPES || size.outWidth !in 16..1_500 || size.outHeight !in 16..1_500) return refused("The image must be a JPEG or PNG of up to 1500 pixels.")
        val file = try {
            save(bytes)
        } catch (_: IOException) {
            return refused("The phone couldn't save the image.")
        }
        val withCover = report.copy(artUrl = Uri.fromFile(file).toString())
        last = withCover
        spotify.heard(withCover)
        return NowPlayingResult("ok", "Got it")
    }

    /** The name comes from the content, never from the message. Only the newest few are kept. */
    private fun save(bytes: ByteArray): File {
        val folder = File(context.cacheDir, "covers").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-256").digest(bytes).take(12).joinToString("") { "%02x".format(it) }
        val file = File(folder, name)
        if (!file.exists()) {
            val part = File(folder, "$name.part")
            part.writeBytes(bytes)
            if (!part.renameTo(file)) throw IOException("rename failed")
        }
        file.setLastModified(System.currentTimeMillis())
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEPT).forEach { it.delete() }
        return file
    }

    private inline fun <reified T> parse(body: String): T? = try {
        AppJson.decodeFromString<T>(body)
    } catch (_: SerializationException) {
        null
    }

    private fun refused(why: String) = NowPlayingResult("error", why)

    private companion object {
        const val LONGEST = 300
        const val DAY = 86_400_000L
        const val KEPT = 12
        val TYPES = setOf("image/jpeg", "image/png")
        val REPEAT = mapOf("off" to RepeatMode.OFF, "all" to RepeatMode.ALL, "one" to RepeatMode.ONE)

        /** Marks that turn the direction of all text after them. */
        val TURNS = ('\u202A'..'\u202E') + ('\u2066'..'\u2069')

        /** Null when nothing readable is left or it is too long. Control characters could break the layout. */
        fun clean(text: String): String? = text.filterNot { it.isISOControl() || it in TURNS }
            .trim().takeIf { it.length in 1..LONGEST }
    }
}

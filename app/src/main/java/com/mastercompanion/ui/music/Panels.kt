package com.mastercompanion.ui.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastercompanion.data.lyrics.LyricsSource
import com.mastercompanion.data.lyrics.LyricsState
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.common.ChoiceRow
import com.mastercompanion.ui.common.IconButton
import com.mastercompanion.ui.common.ListPadding
import com.mastercompanion.ui.common.Message
import com.mastercompanion.ui.common.Scrubber
import com.mastercompanion.ui.common.SettingRow
import com.mastercompanion.ui.common.SidePanel
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.look
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.rounded

@Composable
internal fun MusicPanels(panel: MusicPanel, state: AppState, actions: AppActions, wide: Boolean, open: (MusicPanel) -> Unit, close: () -> Unit) {
    SidePanel(panel == MusicPanel.QUEUE, "Up next", wide, close) {
        if (state.queue.isEmpty()) Message("The queue is empty", "Songs that play next show up here.")
        LazyColumn(contentPadding = ListPadding) {
            itemsIndexed(state.queue) { _, track ->
                MediaRow(track.title, track.artist, { Art(track.thumbUrl ?: track.artUrl, Modifier.size(48.dp), 8.dp) }) {
                    actions.playFromQueue(track); close()
                }
            }
        }
    }
    SidePanel(panel == MusicPanel.DEVICES, "Play on", wide, close) {
        val current = state.playback.device
        if (current?.volume != null && current.supportsVolume) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = palette.dim)
                Scrubber({ current.volume / 100f }, { actions.setVolume((it * 100).toInt()) }, "Volume", Modifier.weight(1f), live = true)
            }
        }
        if (state.devices.isEmpty()) Message("No devices found", "Open Spotify on your PC, phone or speaker and it appears here.")
        LazyColumn(contentPadding = ListPadding) {
            items(state.devices) { d ->
                MediaRow(d.name, if (d.active) "Playing here" else null, { RowIcon(deviceIcon(d.type)) }, d.active) { actions.transferTo(d); close() }
            }
        }
    }
    SidePanel(panel == MusicPanel.LIBRARY, "Library", wide, close) {
        LazyColumn(contentPadding = ListPadding) {
            item { MediaRow("Liked Songs", null, { RowIcon(Icons.Rounded.Favorite) }) { actions.playLikedSongs(); close() } }
            val playlists = state.playlists
            if (playlists == null) item { Loading() }
            items(playlists.orEmpty()) { p ->
                MediaRow(p.name, p.owner.ifBlank { null }, { Art(p.artUrl, Modifier.size(48.dp), 8.dp) }) { actions.playPlaylist(p.uri); close() }
            }
        }
    }
    SidePanel(panel == MusicPanel.VIEWS, "View", wide, close) {
        val icons = listOf(Icons.Rounded.PlayCircle, Icons.Rounded.Album, Icons.Rounded.Lyrics, Icons.Rounded.Schedule, Icons.Rounded.Photo)
        val list = rememberLazyListState()
        // The layouts sit below the views, so bring them up as soon as lyrics are chosen.
        var shownFor by remember { mutableIntStateOf(state.settings.musicView) }
        LaunchedEffect(state.settings.musicView) { if (state.settings.musicView == LYRICS && shownFor != LYRICS) list.animateScrollToItem(MusicViewNames.size); shownFor = state.settings.musicView }
        LazyColumn(state = list, contentPadding = ListPadding) {
            itemsIndexed(MusicViewNames) { i, name ->
                MediaRow(name, null, { RowIcon(icons[i]) }, i == state.settings.musicView) {
                    actions.setMusicView(i)
                    if (i != LYRICS) close()
                }
            }
            if (state.settings.musicView == LYRICS) {
                item {
                    val source = state.lyricsSource ?: (state.lyrics as? LyricsState.Found)?.source
                    SettingRow("Lyrics source", detail = if (source != null) "This song uses ${source.label}" else if (state.lyrics == LyricsState.Loading) "Looking" else "Nothing found for this song", onClick = { open(MusicPanel.LYRICS_SOURCE) }) {
                        Text("Change", style = Type.strong, color = palette.accent)
                    }
                }
                item { Text("Lyrics layout", Modifier.padding(start = 12.dp, top = 20.dp, bottom = 4.dp), style = Type.heading) }
                itemsIndexed(LyricsStyleNames) { i, name ->
                    ChoiceRow(name, i == state.settings.lyricsStyle, { actions.setLyricsStyle(i); close() }, LyricsStyleHints[i])
                }
                item {
                    val size = state.settings.lyricsSize
                    StepRow("Text size", listOf("Small", "Normal", "Large")[size.coerceIn(0, 2)], { actions.setLyricsSize(size - 1) }, { actions.setLyricsSize(size + 1) }, size > 0, size < 2)
                }
                item {
                    val offset = state.lyricsOffset / 1000f
                    StepRow("Timing for this song", if (offset == 0f) "On time" else "%+.1f s".format(java.util.Locale.ROOT, offset), { actions.nudgeLyrics(-250) }, { actions.nudgeLyrics(250) })
                }
            }
        }
    }
    SidePanel(panel == MusicPanel.LYRICS_SOURCE, "Lyrics source", wide, close) { LyricsSources(state, actions) }
}

/** For when the words are missing or belong to another song. Stays open, so the result can be judged. */
@Composable
private fun LyricsSources(state: AppState, actions: AppActions) = LazyColumn(contentPadding = ListPadding) {
    val picked = state.lyricsSource
    item {
        val found = state.lyrics as? LyricsState.Found
        ChoiceRow("Best match", picked == null, { actions.setLyricsSource(null) }, if (picked == null && found != null) "Now from ${found.source.label}" else "Looks in all of them")
    }
    items(LyricsSource.entries) { s -> ChoiceRow(s.label, picked == s, { actions.setLyricsSource(s) }, if (picked == s) pickedHint(state.lyrics) else s.about) }
    item { Text("The app remembers your choice for this song.", Modifier.padding(12.dp), style = Type.small, color = palette.dim) }
}

/** What came of picking this source, so nobody has to close the panel to find out. */
private fun pickedHint(lyrics: LyricsState) = when (lyrics) {
    LyricsState.Loading -> "Looking"
    is LyricsState.Found -> if (lyrics.lyrics.synced) "Found, in time with the music" else "Found, words only"
    is LyricsState.None -> "Doesn't have this song"
    LyricsState.Instrumental -> "Says it's instrumental"
    LyricsState.Offline -> "Can't be reached right now"
}

private val LyricsStyleHints = listOf("Player and lyrics next to each other", "Full screen, scrolls with the song", "One big line at a time", "Fills each line as it is sung", "Every line as a poster")

@Composable
private fun StepRow(label: String, value: String, less: () -> Unit, more: () -> Unit, canLess: Boolean = true, canMore: Boolean = true) = SettingRow(label) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.Rounded.Remove, "$label: less", less, enabled = canLess)
        Text(value, Modifier.width(64.dp), style = Type.strong, textAlign = TextAlign.Center)
        IconButton(Icons.Rounded.Add, "$label: more", more, enabled = canMore)
    }
}

private fun deviceIcon(type: String): ImageVector = when (type.lowercase()) {
    "computer" -> Icons.Rounded.Computer
    "smartphone", "tablet" -> Icons.Rounded.Smartphone
    "tv", "castvideo", "gameconsole" -> Icons.Rounded.Tv
    else -> Icons.Rounded.Speaker
}

@Composable
private fun RowIcon(icon: ImageVector) =
    Box(Modifier.size(48.dp).background(if (look.tiles) palette.raisedHigh else Color.Transparent, rounded(8.dp)), contentAlignment = Alignment.Center) { Icon(icon, null) }

@Composable
private fun MediaRow(title: String, detail: String?, leading: @Composable () -> Unit, selected: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(rounded(12.dp)).clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (selected) palette.accent else palette.text)
            if (detail != null) Text(detail, style = Type.small, color = palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, "Selected", tint = palette.accent)
    }
}

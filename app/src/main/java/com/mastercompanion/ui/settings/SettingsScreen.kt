package com.mastercompanion.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.mastercompanion.BuildConfig
import com.mastercompanion.data.Settings
import com.mastercompanion.data.WakeRole
import com.mastercompanion.data.battery.BatteryMonitor
import com.mastercompanion.data.battery.LimiterState
import com.mastercompanion.data.pc.FoundPc
import com.mastercompanion.data.pc.pairing
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Part
import com.mastercompanion.data.spotify.SongSource
import com.mastercompanion.data.spotify.SpotifyAuth
import com.mastercompanion.data.update.UpdateState
import com.mastercompanion.server.Bridge
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.common.Button
import com.mastercompanion.ui.common.ButtonKind
import com.mastercompanion.ui.common.ChoiceRow
import com.mastercompanion.ui.common.Field
import com.mastercompanion.ui.common.SettingRow
import com.mastercompanion.ui.common.SwitchRow
import com.mastercompanion.ui.common.describe
import com.mastercompanion.ui.common.isWide
import com.mastercompanion.ui.dial.Cases
import com.mastercompanion.ui.home.Clock
import com.mastercompanion.ui.home.ClockNames
import com.mastercompanion.ui.music.SpotifyGreen
import com.mastercompanion.ui.music.clockTime
import com.mastercompanion.ui.power.Limit
import com.mastercompanion.ui.theme.CompanionTheme
import com.mastercompanion.ui.theme.Looks
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.pageBackground
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.rounded

enum class Section(val title: String) {
    BACKGROUND("Background"), THEME("Theme"), DISPLAY("Clock and screen"), MUSIC("Music"), PC("Wake PC"), DOCK("Dock and battery"), PAD("Macro pad"), ABOUT("App and updates")
}

@Composable
fun SettingsScreen(state: AppState, actions: AppActions, initial: Section = Section.BACKGROUND) {
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        if (isWide(maxWidth, maxHeight)) {
            var section by rememberSaveable { mutableStateOf(initial) }
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.width(188.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Section.entries.forEach { s ->
                        val on = s == section
                        Box(
                            Modifier.fillMaxWidth().clip(rounded(12.dp)).background(if (on) palette.raisedHigh else Color.Transparent)
                                .clickable(role = Role.Tab) { section = s }.semantics { selected = on }
                                .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { Text(s.title, style = Type.strong, color = if (on) palette.text else palette.dim) }
                    }
                }
                androidx.compose.runtime.key(section) {
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 14.dp)) {
                        SectionBody(section, state, actions)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 20.dp)) {
                Text("Settings", Modifier.padding(horizontal = 12.dp).semantics { heading() }, style = Type.title)
                Section.entries.forEach { s ->
                    Text(s.title, Modifier.padding(start = 12.dp, top = 28.dp, bottom = 4.dp).semantics { heading() }, style = Type.heading, color = palette.accent)
                    SectionBody(s, state, actions)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.SectionBody(section: Section, state: AppState, actions: AppActions) = when (section) {
    Section.BACKGROUND -> Background(state, actions)
    Section.THEME -> Themes(state, actions)
    Section.DISPLAY -> Display(state, actions)
    Section.MUSIC -> Music(state, actions)
    Section.PC -> Pc(state, actions)
    Section.DOCK -> Dock(state, actions)
    Section.PAD -> Pad(state, actions)
    Section.ABOUT -> About(state, actions)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(content: @Composable () -> Unit) = FlowRow(
    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
) { content() }

@Composable
private fun Note(text: String, color: Color = palette.dim) = Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = Type.small, color = color)

/** What runs without the app on screen, and what stops when it doesn't. */
@Composable
private fun Background(state: AppState, a: AppActions) {
    val s = state.settings
    SwitchRow(
        "Run in the background", s.runInBackground, a::setRunInBackground,
        detail = if (s.runInBackground) "Off: the app only works while it is open on the screen." else "The app only works while it is open on the screen. It stops a few seconds after you leave it or the screen turns off.",
    )
    SwitchRow(
        "Start with the phone", s.startWithPhone, a::setStartWithPhone,
        detail = when {
            !s.runInBackground -> "Has no effect while running in the background is off."
            s.startWithPhone -> "Off: after a restart nothing runs until you open the app."
            else -> "After a restart nothing runs until you open the app."
        },
    )
    val needs = s.backgroundNeeds()
    if (needs.isNotEmpty()) {
        Text(
            if (s.runInBackground) "What would stop without it" else "What stops when you leave the app",
            Modifier.padding(start = 12.dp, top = 20.dp, bottom = 4.dp).semantics { heading() }, style = Type.heading,
        )
        needs.forEach { (name, without) -> SettingRow(name, detail = without) }
        if (s.runInBackground && !s.startWithPhone) Note("After a restart of the phone, these wait until you open the app.", palette.bad)
    }
    Note("The Wake PC widget and quick settings tile work either way.")
    Text("Close the app", Modifier.padding(start = 12.dp, top = 20.dp, bottom = 4.dp).semantics { heading() }, style = Type.heading)
    Note(
        if (s.runInBackground) "Stops everything until you open the app again" + (if (s.startWithPhone) " or the phone restarts" else "") + ". The switches above stay as they are."
        else "Closes the screen and stops everything at once.",
    )
    if (state.limiter == LimiterState.HOLDING) Note("Charging is paused right now. It is switched back on first.")
    Buttons { Button("Close for now", a::closeApp) }
    if (state.notificationsAllowed) Note("The same buttons are in the app's notification. Swipe down from the top of the screen and expand it.")
    else {
        Note("Allow notifications to get the same buttons when you swipe down from the top of the screen.")
        Buttons { Button("Allow notifications", a::openNotificationSettings, kind = ButtonKind.PLAIN) }
    }
}

/** What is switched on and needs the service, with what happens without it. */
private fun Settings.backgroundNeeds(): List<Pair<String, String>> = buildList {
    if (chargeLimitEnabled) add("Charge limit" to "The phone charges to 100% again, and there is no reminder to unplug.")
    if (wakeRole == WakeRole.HUB) add("Waking the PC for other phones" to "Other phones can't wake your PC through this one.")
    if (bridgeEnabled) add("Macro pad and song from the PC" to "Keys, the web remote and the PC script can't reach this phone.")
    if (launchOnCharge) add("Opening on the dock" to "The clock doesn't open by itself when charging starts.")
}

/** Next to a feature that is on but can't work without the app on screen. */
@Composable
fun BackgroundOff(settings: Settings) {
    if (!settings.runInBackground) Note("Only while the app is open, because running in the background is off.", palette.bad)
}

/** Each choice is drawn in its own design, so there is no need to try them all. */
@Composable
private fun Themes(state: AppState, a: AppActions) = Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val ring = palette.accent
    Looks.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { option ->
                val on = option.id == state.settings.theme
                CompanionTheme(option) {
                    Column(
                        Modifier.weight(1f).border(if (on) 2.dp else 1.dp, if (on) ring else palette.line, rounded(16.dp)).clip(rounded(16.dp)).pageBackground()
                            .clickable(role = Role.RadioButton) { a.setTheme(option.id) }.semantics { selected = on }.padding(14.dp),
                    ) {
                        Clock(0, state.settings.use24Hour, Modifier.fillMaxWidth().height(58.dp), previewTime)
                        Text(option.name, Modifier.padding(top = 10.dp), style = Type.heading, color = palette.accent)
                        Text(option.about, style = Type.small, color = palette.dim, minLines = 2, maxLines = 2)
                    }
                }
            }
        }
    }
}

private val previewTime = java.time.LocalDateTime.of(2026, 1, 1, 10, 8)

@Composable
private fun Display(state: AppState, a: AppActions) {
    val s = state.settings
    SwitchRow("Dial player", s.dialPlayer, a::setDialPlayer, detail = "Turns the clock and music pages into an old music player. Circle the dial with a finger for the volume, press its middle for lyrics.")
    if (s.dialPlayer) {
        SettingRow("Dial player body", detail = Cases[s.dialCase.coerceIn(Cases.indices)].name, onClick = { a.setDialCase((s.dialCase + 1) % Cases.size) }) { Text("Next colour", style = Type.strong, color = palette.accent) }
        SwitchRow("Dial player night screen", s.dialNight, a::setDialNight, detail = "Dims the metal and turns the screen dark.")
    }
    SettingRow("Clock style", detail = "${ClockNames.getOrElse(s.clockStyle) { "Digital" }}. Or hold the clock on the home screen.", onClick = { a.setClockStyle((s.clockStyle + 1) % ClockNames.size) }) {
        Text("Next style", style = Type.strong, color = palette.accent)
    }
    SwitchRow("24-hour time", s.use24Hour, a::setUse24Hour)
    SwitchRow("Fade out the controls", s.fadeControls, a::setFadeControls, detail = "The menu and buttons disappear from the clock and music after a few seconds. Tap to bring them back.")
    SwitchRow("Shift pixels", s.pixelShift, a::setPixelShift, detail = "Moves the clock slightly every minute to protect the screen.")
    SwitchRow("Next calendar event", s.showCalendar && state.calendarAllowed, a::setShowCalendar, detail = "Shown next to the date.")
}

@Composable
private fun Music(state: AppState, a: AppActions) {
    when (state.connection) {
        Connection.CONNECTED -> {
            SettingRow("Spotify is connected", detail = "If playlists or likes don't work, connect again to renew permissions.")
            Buttons {
                Button("Connect again", a::connectSpotify)
                Button("Disconnect", a::disconnectSpotify, kind = ButtonKind.PLAIN)
            }
            SpotifyLimits(state, a)
            SongSources(state, a)
        }
        else -> {
            SettingRow(if (state.connection == Connection.EXPIRED) "Spotify signed you out" else "Spotify is not connected", detail = "Controlling playback needs Spotify Premium.")
            Buttons { Button("Connect Spotify", a::connectSpotify, color = SpotifyGreen) }
        }
    }
    var advanced by rememberSaveable { mutableStateOf(false) }
    if (!advanced) {
        Buttons { Button("Use my own Spotify app", { advanced = true }, kind = ButtonKind.PLAIN) }
    } else {
        var id by rememberSaveable { mutableStateOf(state.settings.spotifyClientId) }
        Note("Only needed if the built-in one stops accepting logins, or keeps being paused because other people use it too. Create an app in Spotify's developer dashboard, add the redirect address ${SpotifyAuth.REDIRECT_URI}, and paste its client ID here. Leave it empty to use the built-in one.")
        Field("Client ID", id, { id = it }, Modifier.padding(horizontal = 12.dp))
        Buttons { Button("Save and connect", { a.setSpotifyClientId(id); a.connectSpotify() }, kind = ButtonKind.PRIMARY) }
    }
}

/** Spotify doesn't tell apps how much is left, so this shows what is known: our requests and what it refused. */
@Composable
private fun SpotifyLimits(state: AppState, a: AppActions) {
    val h24 = state.settings.use24Hour
    val now = System.currentTimeMillis()
    val held = state.spotifyLimits.filterValues { it > now }
    val usage = state.spotifyUsage
    val last = if (usage.lastAnswer == 0L) "No answer from Spotify yet." else "Last answer at ${clockTime(usage.lastAnswer, h24)}."
    SettingRow(
        if (held.isEmpty()) "No Spotify limits right now" else "Spotify is limiting this app",
        detail = "$last ${usage.lastHour} requests in the last hour.",
    )
    held.forEach { (part, until) -> Note("${part.label}: back at ${clockTime(until, h24)}", palette.bad) }
    if (Part.PLAYER in held && state.songSource != SongSource.SPOTIFY) Note("The song stays up to date, because it comes from ${state.songSource.label}.", palette.good)
    if (held.isNotEmpty()) Note("Everything else keeps working. Signing in again doesn't lift a limit.")
    Buttons { Button("Check now", a::checkSpotify) }
}

/** Where the song comes from, and how to need Spotify's servers less. */
@Composable
private fun SongSources(state: AppState, a: AppActions) {
    val source = state.songSource
    SettingRow(
        "The song comes from ${source.label}",
        detail = if (source == SongSource.SPOTIFY) "The app asks them every 4 seconds while music plays. With one of the ways below it hardly has to ask, and a limit can't stop the song."
        else "Spotify's servers are only asked about new songs and, every few minutes, the device and volume.",
    )
    SettingRow(
        "From your PC",
        detail = when {
            source == SongSource.PC -> "Connected."
            !state.settings.bridgeEnabled -> "Turn on Remote control under Macro pad first."
            else -> "Run now_playing.ps1 on the PC where Spotify plays. The README explains how."
        },
    )
    SwitchRow("From Spotify on this phone", state.settings.phoneSongs, a::setPhoneSongs, detail = "For when Spotify runs on this phone. Android calls this notification access. The app only looks at Spotify's player and doesn't read notifications.")
    if (state.settings.phoneSongs && !state.phoneSongsAllowed) {
        Note("Android doesn't allow it yet. Turn on Master Companion in the list that opens.", palette.bad)
        Buttons { Button("Allow", a::allowPhoneSongs) }
    }
}

@Composable
private fun Pc(state: AppState, a: AppActions) {
    val s = state.settings
    val remote = s.wakeRole == WakeRole.REMOTE && s.relayKey.isNotBlank()
    var editing by rememberSaveable { mutableStateOf(false) }
    if (s.hasPc) {
        SettingRow(s.pcName.ifBlank { "My PC" }, detail = listOf(s.pcMac, s.pcIp).filter { it.isNotBlank() }.joinToString("   "))
    } else {
        SettingRow("No PC added", detail = if (remote) "Not needed here: the phone at home knows it." else "Turn the PC on, connect this phone to the same Wi-Fi once, then search.")
    }
    Buttons {
        if (s.hasPc || remote) Button("Wake now", a::wakePc, kind = ButtonKind.PRIMARY)
        Button(if (state.scanning) "Searching" else "Find my PC", a::scanForPc, enabled = !state.scanning)
        Button("Enter by hand", { editing = !editing }, kind = ButtonKind.PLAIN)
    }
    if (s.hasPc || remote) Note("Status: " + state.wake.describe(state.pcUp, remote).replaceFirstChar { it.lowercase() })
    state.found?.let { found ->
        found.forEach { pc: FoundPc ->
            SettingRow(pc.name, detail = "${pc.ip}   ${pc.mac}", onClick = { a.savePc(pc.name, pc.mac, pc.ip) }) {
                Text(if (pc.mac == s.pcMac) "Added" else "Add", style = Type.strong, color = palette.accent)
            }
        }
        if (state.scanning) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), color = palette.dim, strokeWidth = 3.dp)
        else if (found.isEmpty()) Note("Nothing found. Check that both are on the same network and that Windows treats it as a private network, or enter the MAC address by hand.")
    }
    if (editing) {
        var name by rememberSaveable { mutableStateOf(s.pcName) }
        var mac by rememberSaveable { mutableStateOf(s.pcMac) }
        var ip by rememberSaveable { mutableStateOf(s.pcIp) }
        var bad by remember { mutableStateOf(false) }
        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Field("Name", name, { name = it }, placeholder = "Desktop")
            Field("MAC address", mac, { mac = it; bad = false }, placeholder = "A1:B2:C3:D4:E5:F6")
            Field("IP address, optional. Used to see whether the PC is on.", ip, { ip = it }, placeholder = "192.168.1.20")
        }
        if (bad) Note("That MAC address isn't complete. It has 12 characters from 0–9 and A–F.", palette.bad)
        Buttons { Button("Save PC", { if (a.savePc(name, mac, ip)) editing = false else bad = true }, kind = ButtonKind.PRIMARY) }
    }

    Text("Wake from anywhere", Modifier.padding(start = 12.dp, top = 20.dp, bottom = 4.dp).semantics { heading() }, style = Type.heading)
    Note("A PC can only be woken from inside its own network. So one phone stays home on the dock and sends the signal, and any other phone can ask it to, over mobile data or any Wi-Fi.")
    ChoiceRow("Off", s.wakeRole == WakeRole.OFF, { a.setWakeRole(WakeRole.OFF) }, "Wakes the PC only on your home network.")
    ChoiceRow("This phone stays home", s.wakeRole == WakeRole.HUB, { a.setWakeRole(WakeRole.HUB) }, "Listens for wake requests, also with the screen off.")
    ChoiceRow("This phone goes places", s.wakeRole == WakeRole.REMOTE, { a.setWakeRole(WakeRole.REMOTE) }, "Asks the phone at home to wake the PC.")
    when (s.wakeRole) {
        WakeRole.OFF -> Unit
        WakeRole.HUB -> Hub(state, a)
        WakeRole.REMOTE -> Remote(state, a)
    }
}

@Composable
private fun Hub(state: AppState, a: AppActions) {
    val s = state.settings
    val code = s.pairing?.toString() ?: return
    BackgroundOff(s)
    if (!s.hasPc) Note("Add your PC above first, or there is nothing to wake.", palette.bad)
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Qr(code, Modifier.size(168.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (state.hubOnline) "Listening" else "Connecting", style = Type.strong, color = if (state.hubOnline) palette.good else palette.dim)
            Text("On the other phone, open Wake PC, choose “This phone goes places” and scan this code. Whoever has the code can wake your PC, so don't post it.", style = Type.small, color = palette.dim)
        }
    }
    Buttons {
        Button("Copy code", { a.copy("Pairing code", code) })
        Button("Make a new code", { a.newPairing(s.relayServer) }, kind = ButtonKind.PLAIN)
    }
    RelayServer(state, a)
}

@Composable
private fun RelayServer(state: AppState, a: AppActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open) {
        Buttons { Button("Use my own relay server", { open = true }, kind = ButtonKind.PLAIN) }
        return
    }
    var server by rememberSaveable { mutableStateOf(state.settings.relayServer) }
    Note("Requests pass through an ntfy server, signed so nobody can fake one. The public ntfy.sh works as is; you can also run your own. Changing it makes a new code.")
    Field("Server", server, { server = it }, Modifier.padding(horizontal = 12.dp))
    Buttons { Button("Save server", { a.newPairing(server); open = false }) }
}

@Composable
private fun Remote(state: AppState, a: AppActions) {
    if (state.settings.pairing != null) Note("Paired. Wake now, the widget and the quick settings tile work from anywhere.", palette.good)
    else Note("Scan the code shown on the phone that stays home.")
    var code by rememberSaveable { mutableStateOf("") }
    var bad by remember { mutableStateOf(false) }
    Buttons { Button("Scan code", a::scanPairing, kind = if (state.settings.pairing == null) ButtonKind.PRIMARY else ButtonKind.SECONDARY) }
    Field("Or paste the code", code, { code = it; bad = false }, Modifier.padding(horizontal = 12.dp), placeholder = "mcwake1|…")
    if (bad) Note("That isn't a pairing code. It starts with mcwake1.", palette.bad)
    if (code.isNotBlank()) Buttons { Button("Pair", { if (a.acceptPairing(code)) code = "" else bad = true }, kind = ButtonKind.PRIMARY) }
}

@Composable
private fun Qr(text: String, modifier: Modifier) {
    val bitmap = remember(text) {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
        Bitmap.createBitmap(IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) 0xFF000000.toInt() else -1 }, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(bitmap, "Pairing code", modifier.clip(rounded(12.dp)), filterQuality = FilterQuality.None)
}

@Composable
private fun Dock(state: AppState, a: AppActions) {
    val s = state.settings
    SwitchRow("Open when charging starts", s.launchOnCharge, a::setLaunchOnCharge, detail = "Shows the clock when you put the phone on the dock.")
    if (s.launchOnCharge) BackgroundOff(s)
    if (s.launchOnCharge && !state.canOpenOnDock) {
        Note("This Android version needs one more permission for that.", palette.bad)
        Buttons { Button("Allow", a::allowOpeningOnDock) }
    }
    Limit(state, a)
    if (BatteryMonitor.isHuawei) {
        SettingRow("Huawei app launch", detail = "Set Master Companion to “Manage manually” and allow all three switches. Otherwise EMUI closes it when the screen is off.")
        Buttons { Button("Open app launch settings", a::openHuaweiLaunchSettings) }
    }
    if (!state.batteryExempt && s.runInBackground) {
        SettingRow("Don't let Android pause it", detail = "Lets the charge limit and wake requests work while the screen is off.")
        Buttons { Button("Allow", a::askBatteryExemption) }
    }
}

@Composable
private fun Pad(state: AppState, a: AppActions) {
    val s = state.settings
    SwitchRow("Remote control", s.bridgeEnabled, a::setBridgeEnabled, detail = "Lets a macro pad or a browser on your network control the dock.")
    if (!s.bridgeEnabled) return
    BackgroundOff(s)
    val address = state.address
    SettingRow(
        "Address",
        detail = when {
            !state.bridgeRunning -> "Couldn't start. Another app may be using port ${Bridge.PORT}."
            address == null -> "Connect to Wi-Fi to use it. Over USB it is 127.0.0.1:${Bridge.PORT}."
            else -> "http://$address:${Bridge.PORT}"
        },
        onClick = address?.let { { a.copy("Address", "http://$it:${Bridge.PORT}") } },
    ) { if (address != null) Text("Copy", style = Type.strong, color = palette.accent) }
    SettingRow("Access token", onClick = { a.copy("Access token", s.bridgeToken) }) { Text("Copy", style = Type.strong, color = palette.accent) }
    SelectionContainer { Note(s.bridgeToken) }
    Note("Paste the token into companion_bridge.ahk, or open the address in a browser and enter it there.")
    Buttons { Button("Make a new token", a::newBridgeToken, kind = ButtonKind.PLAIN) }
}

@Composable
private fun About(state: AppState, a: AppActions) {
    val update = state.update
    SettingRow(
        "Master Companion ${BuildConfig.VERSION_NAME}",
        detail = when (update) {
            UpdateState.Idle -> null
            UpdateState.Checking -> "Checking for updates"
            UpdateState.UpToDate -> "This is the newest version."
            is UpdateState.Available -> "Version ${update.version} is available."
            is UpdateState.Downloading -> "Downloading, ${update.percent}%"
            UpdateState.Installing -> "Installing. Android may ask you to confirm."
            is UpdateState.Failed -> update.reason
        },
    )
    Buttons {
        if (update is UpdateState.Available) Button("Install ${update.version}", a::installUpdate, kind = ButtonKind.PRIMARY)
        else Button("Check for updates", a::checkForUpdate, enabled = update !is UpdateState.Checking && update !is UpdateState.Downloading && update !is UpdateState.Installing)
    }
    if (update is UpdateState.Available && update.notes.isNotBlank()) Note(update.notes.take(1_200))
    SwitchRow("Check automatically", state.settings.autoCheckUpdates, a::setAutoCheckUpdates, detail = "Once each time the app opens. Shows a dot here, never a pop-up.")
    Note("Typefaces: Figtree, Jost, Nunito, Bodoni Moda and DSEG, under the SIL Open Font License. Lyrics: LRCLIB, AMLL TTML DB and lyrics.ovh.")
}


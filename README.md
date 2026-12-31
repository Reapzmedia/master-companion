# Master Companion

Turns a docked Android phone into a clock, a Spotify player and a wake button for your PC. Made for Android 9 and newer, and laid out for the Huawei P20 Lite. Root is optional.

**[Download the app](https://github.com/Reapzmedia/master-companion/releases/latest/download/app-release.apk)** · [What's new](https://github.com/Reapzmedia/master-companion/releases/latest)

![Themes](docs/themes.jpg)

## What it does

- **Clock.** Nine styles: Digital, Analog, Flip, Words, Seconds, Stacked, Orbit, Dots and Rings. Hold the clock to switch.
- **Six themes.** Midnight, Daylight, Elegant, Minimal, Radio and Dusk, each with its own colours, typeface and corners.
- **An empty screen.** On the clock and music pages the menu and buttons fade after five seconds. Tap to bring them back, swipe to change page.
- **Spotify.** Play, skip, seek, shuffle, repeat, like, volume, queue, playlists and switching devices. Views: Player, Vinyl, Lyrics, Clock and Artwork.
- **Dial player.** Turns the clock and music pages into an old music player: circle the brushed dial for the volume, press its middle for lyrics. Turn it on under Settings > Clock and screen.
- **Lyrics.** Five layouts: Side by side, Flow, Spotlight, Karaoke and Poster. Text size and timing can be adjusted. The words come from three sources, see [Lyrics](#lyrics).
- **Wake PC.** At home over Wi-Fi, or from anywhere through a phone that stays home.
- **Battery.** Level, power, temperature and history. With root, charging stops at the limit you set; without root you get a notification.
- **Macro pad.** Keys on the PC control the dock.
- **Song from the PC.** A small script tells the dock what Spotify plays on the PC, so Spotify's limits can't stop it.

![Clocks](docs/clocks.jpg)
![Music](docs/music.jpg)
![Dial player](docs/dial.jpg)

## Install

1. On the phone, open the [latest APK](https://github.com/Reapzmedia/master-companion/releases/latest/download/app-release.apk).
2. If Android asks, allow your browser to install apps.
3. Open Master Companion and connect Spotify on the Music page.

### Updates

The app looks for a new version when it starts. Install it, or check yourself, under Settings > App and updates. Your settings stay.

**Coming from 1.x?** Version 2 is a rebuild. Connect Spotify again, pair your phones again under Settings > Wake PC, and copy the new token from Settings > Macro pad into the PC script. Audio from the PC was removed.

### Running in the background

The app keeps running when you leave it, because some features need that: the charge limit, waking the PC for other phones, the macro pad and the song from the PC, and opening on the dock. If you don't use them, or want to save battery, open Settings > Background:

- **Run in the background.** Off means the app only works while it is open on the screen. It stops about ten seconds after you leave it or the screen turns off. The page lists what that stops for you.
- **Start with the phone.** Off means nothing runs after a restart until you open the app.

Both are on at first. The app's notification has the same controls: swipe down from the top of the screen and expand it.

- **Turn off background** changes the setting, so it stays off.
- **Close for now** stops everything until you open the app again or the phone restarts. It changes no setting.

If the charge limit has paused charging, the app switches charging back on before it stops. It can't do that when it is ended by force, for example with "Force stop" or "Stop" in Android's list of active apps. Then open the app once, or restart the phone. The Wake PC widget and quick settings tile work either way.

### On a Huawei

EMUI closes background apps. Go to Settings > Battery > App launch, find Master Companion, turn off automatic management and leave all three switches on. Without this, wake requests can be missed while the screen is off.

## Set up

**Spotify.** Swipe to Music and connect. Controlling playback needs Spotify Premium, which is Spotify's rule. If you use your own Spotify app, register `mastercompanion://spotify/callback` as its redirect URI and enter the client ID under Settings > Music.

### Keep the song going when Spotify limits the app

Spotify limits how often an app may ask it things, and can hold back one kind of request for hours. The rest keeps working. Settings > Music shows what is held back, when it returns and where the song comes from. Signing in again doesn't change that, and the app always waits until Spotify allows it to ask again.

Without help the app asks Spotify every 4 seconds while music plays, up to 900 times an hour. There are two ways to get the song without asking:

- **From your PC**, when Spotify plays there. Run [pc/nowplaying](pc/nowplaying/README.md) on the PC. Song, cover, position, shuffle and repeat then arrive within about a second.
- **From Spotify on this phone.** Turn on Settings > Music > "From Spotify on this phone" and allow notification access. Android has no smaller permission for this. The app only looks at Spotify's player and doesn't read notifications.

Spotify is then asked once about a new song (for the like button, queue and a sharper cover) and every few minutes for the device and volume. If you change the volume in Spotify itself, the dock can show the old one until then. Buttons on the dock still go through Spotify. When neither way is available, the app goes back to asking every 4 seconds.

### Lyrics

The app looks in [LRCLIB](https://lrclib.net) first, then in the [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) and [lyrics.ovh](https://github.com/NTag/lyrics.ovh). Lyrics in time with the music win over plain words, and must fit the length of the song. The first two have timed lyrics, lyrics.ovh only has words. None of them needs a key, and no source has every song.

Wrong words? On the Lyrics view, open Change view > Lyrics source and pick another one. The app remembers it for that song.

**Wake PC.** Turn on Wake-on-LAN in the PC's BIOS and network adapter, then use Settings > Wake PC > Find my PC while it is running.

**Wake from anywhere.** A PC can only be woken from inside its own network, so something at home has to stay on:

1. On the docked phone choose "This phone stays home". It shows a QR code.
2. On the other phone choose "This phone goes places" and scan the code.

Requests are signed with the key in the code and pass through [ntfy.sh](https://ntfy.sh), or your own ntfy server. Anyone who has the code can wake the PC, so don't post it.

A Raspberry Pi or NAS can do the job instead of a phone:

```
python3 pc/relay/wake_relay.py --mac A1:B2:C3:D4:E5:F6 --ip 192.168.1.20
```

**Macro pad.** See [pc/ahk](pc/ahk/README.md).

## Develop

Build with JDK 17 or 21 and the Android SDK (platform 34):

```
gradlew.bat assembleRelease
```

The APK is in `app/build/outputs/apk/release`. It is signed with your computer's debug key, so it only installs over versions built on the same computer. If Android says it conflicts with the installed app, uninstall that one first. That also removes its settings.

```
./gradlew testDebugUnitTest            # logic, Spotify, bridge, background and fading
./gradlew testDebugUnitTest -Pscreens  # also draws every screen into app/build/screens
python3 -m unittest discover pc/relay  # the relay
python -m unittest discover pc/nowplaying  # the song from the PC, needs Windows
```

- `ui/theme/Theme.kt` holds the themes. Add a `Look` to the list and it appears everywhere.
- `ui/home/Clocks.kt` and `ui/music/LyricsView.kt` hold the clock styles and lyrics layouts.
- `ui/common/Motion.kt` is how controls fade. It moves layers only and never lays out again, because the P20 Lite is slow at that.
- `data/lyrics/LyricsRepository.kt` asks the lyrics sources. `SpotifyRepository.heard` takes songs from players next to the app.
- `data/` talks to Spotify, the battery, the PC and the relay. `server/` is the macro pad bridge.

## Licences

The app is under the licence in [LICENSE](LICENSE). The typefaces Figtree, Jost, Nunito, Bodoni Moda, DSEG and DotGothic16 are under the SIL Open Font License, in [third_party](third_party).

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
- **Lyrics.** Five layouts: Side by side, Flow, Spotlight, Karaoke and Poster. Text size and timing can be adjusted. The words come from [LRCLIB](https://lrclib.net), so not every song has them.
- **Wake PC.** At home over Wi-Fi, or from anywhere through a phone that stays home.
- **Battery.** Level, power, temperature and history. With root, charging stops at the limit you set; without root you get a notification.
- **Macro pad.** Keys on the PC control the dock.

![Clocks](docs/clocks.jpg)
![Music](docs/music.jpg)

## Install

1. On the phone, open the [latest APK](https://github.com/Reapzmedia/master-companion/releases/latest/download/app-release.apk).
2. If Android asks, allow your browser to install apps.
3. Open Master Companion and connect Spotify on the Music page.

### Updates

The app looks for a new version when it starts. Install it, or check yourself, under Settings > App and updates. Your settings stay.

**Coming from 1.x?** Version 2 is a rebuild. Connect Spotify again, pair your phones again under Settings > Wake PC, and copy the new token from Settings > Macro pad into the PC script. Audio from the PC was removed.

### On a Huawei

EMUI closes background apps. Go to Settings > Battery > App launch, find Master Companion, turn off automatic management and leave all three switches on. Without this, wake requests can be missed while the screen is off.

## Set up

**Spotify.** Swipe to Music and connect. Controlling playback needs Spotify Premium, which is Spotify's rule. If you use your own Spotify app, register `mastercompanion://spotify/callback` as its redirect URI and enter the client ID under Settings > Music.

Spotify limits how often an app may ask it things, and can hold back one kind of request for hours. The rest keeps working. Settings > Music shows what is held back and when it returns. Signing in again doesn't change that.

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
./gradlew testDebugUnitTest            # logic, Spotify, bridge and fading
./gradlew testDebugUnitTest -Pscreens  # also draws every screen into app/build/screens
python3 -m unittest discover pc/relay  # the relay
```

- `ui/theme/Theme.kt` holds the themes. Add a `Look` to the list and it appears everywhere.
- `ui/home/Clocks.kt` and `ui/music/LyricsView.kt` hold the clock styles and lyrics layouts.
- `ui/common/Motion.kt` is how controls fade. It moves layers only and never lays out again, because the P20 Lite is slow at that.
- `data/` talks to Spotify, the battery, the PC and the relay. `server/` is the macro pad bridge.

## Licences

The app is under the licence in [LICENSE](LICENSE). The typefaces Figtree, Jost, Nunito, Bodoni Moda, DSEG and DotGothic16 are under the SIL Open Font License, in [third_party](third_party).

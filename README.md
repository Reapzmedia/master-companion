# Master Companion

Turns a docked Android phone into a clock, a Spotify player and a wake button for your PC. Made for Android 9 and newer, and laid out for the Huawei P20 Lite. Root is optional.

![Themes](docs/themes.jpg)

## What it does

- **Clock.** Nine styles: Digital, Analog, Flip, Words, Seconds, Stacked, Orbit, Dots and Rings. Hold the clock to switch.
- **Six themes.** Midnight, Daylight, Elegant, Minimal, Radio and Dusk, each with its own colours, typeface and corners.
- **An empty screen.** On the clock and music pages the menu and buttons fade after five seconds. Tap to bring them back, swipe to change page.
- **Spotify.** Play, skip, seek, shuffle, repeat, like, volume, queue, playlists and switching devices. Views: Player, Vinyl, Lyrics, Clock and Artwork.
- **Lyrics.** Five layouts: Side by side, Flow, Spotlight, Karaoke and Poster. Text size and timing can be adjusted.
- **Wake PC.** At home over Wi-Fi, or from anywhere through a phone that stays home.
- **Battery.** Level, power, temperature and history. With root, charging stops at the limit you set; without root you get a notification.
- **Macro pad.** Keys on the PC control the dock.

![Clocks](docs/clocks.jpg)
![Music](docs/music.jpg)

## Install

Build the app on the computer that made your earlier versions, so that it is signed with the same key and installs over them:

```
gradlew.bat assembleRelease
```

The APK is in `app/build/outputs/apk/release`. If Android says the app conflicts with the installed one, the key is different: uninstall the old version first. That also removes its settings.

### On a Huawei

EMUI closes background apps. Go to Settings > Battery > App launch, find Master Companion, turn off automatic management and leave all three switches on. Without this, wake requests can be missed while the screen is off.

## Set up

**Spotify.** Swipe to Music and connect. Controlling playback needs Spotify Premium, which is Spotify's rule. If you use your own Spotify app, register `mastercompanion://spotify/callback` as its redirect URI and enter the client ID under Settings > Music.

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

The app is under the licence in [LICENSE](LICENSE). The typefaces Figtree, Jost, Nunito, Bodoni Moda and DSEG are under the SIL Open Font License, in [third_party](third_party).

# Master Companion 2.0.1

Rebuilt from the ground up.

### New
- Six themes, nine clock styles and five lyrics layouts.
- The menu and buttons fade away on the clock and music pages.
- Waking the PC works from any network, through a phone, Raspberry Pi or NAS at home.
- New views for music: Vinyl, Lyrics, Clock and Artwork.
- Settings > Music shows what Spotify is limiting, when it's back, and how often the app has asked.

### Fixed
- One request refused by Spotify no longer stops the song, artwork and lyrics for hours. Only the refused part waits.
- Songs changed on another device show up within about 4 seconds, also when skipping quickly.
- Battery current was misread on phones that report milliamps, and missing values were made up. Values the phone doesn't report are now left out.
- Setting a charge limit could freeze the battery reading.
- Spotify no longer signs out by itself, crashes when resuming, or breaks on podcasts and local files.
- The macro pad bridge had a shared default token. Each phone now makes its own.

### Removed
- Audio from the PC.
- Firebase.

### After updating
- Connect Spotify again under Settings > Music.
- Pair the phones again under Settings > Wake PC.
- Copy the new token from Settings > Macro pad into `companion_bridge.ahk`.

# Master Companion 2.0.0

Rebuilt from the ground up.

### New
- Six themes, nine clock styles and five lyrics layouts.
- The menu and buttons fade away on the clock and music pages.
- Waking the PC works from any network, through a phone, Raspberry Pi or NAS at home.
- New views for music: Vinyl, Lyrics, Clock and Artwork.

### Fixed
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

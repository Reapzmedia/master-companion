# Master Companion 2.1.0

### New
- Dial player: turns the clock and music pages into an old music player. Circle the brushed dial with a finger for the volume and press its middle for lyrics. Turn it on under Settings > Clock and screen.
- Two more places to look for lyrics. Pick another source when the words are wrong.
- The song can come straight from your PC or from Spotify on the phone, so Spotify's limits can't stop it. See the README to set it up.
- Settings > Background: choose whether the app runs in the background and starts with the phone.
- The app's notification has two buttons: turn off background, and close for now.

### Better
- Less work in the background. The battery is read every 5 minutes instead of every 15 seconds, unless the charge limit needs it.
- Closing the app switches charging back on first if the charge limit had paused it.

### Coming from 1.x
- Version 2 is a rebuild. Audio from the PC was removed.
- Connect Spotify again under Settings > Music.
- Pair the phones again under Settings > Wake PC.
- Copy the new token from Settings > Macro pad into `companion_bridge.ahk`.

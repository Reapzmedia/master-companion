# Song from the PC

Tells the dock which song Spotify plays on this PC. The dock then hardly has to ask Spotify's servers, and keeps showing the song when they limit the app.

1. On the phone, open Settings > Macro pad and turn on Remote control.
2. On the PC, open a terminal in this folder and run:

   ```
   powershell -ExecutionPolicy Bypass -File now_playing.ps1
   ```

3. Paste the address and the token from that settings page. Settings > Music on the phone now says "The song comes from your PC".
4. To start it with Windows, without a window, close it with Ctrl+C and run it once more with `-Install`. It keeps running in this window until you close it, and starts by itself the next time you sign in. Leave the script where it is.

Needs Windows 10 (1809) or newer and the Spotify app, not the web player. Nothing has to be installed.

| Option | What it does |
| --- | --- |
| `-Install` | Also starts it with Windows |
| `-Remove` | Undoes that and forgets the address and token |
| `-Setup` | Asks for the address and token again |
| `-Once` | Sends the song once and says how it went |

**If the phone can't be reached:** its address may have changed. Give it a fixed one in your router, then run `-Setup`. Over USB, run `pc/scripts/setup_usb.bat` and use `127.0.0.1`.

**What it sends.** Title, artist, album, cover, position, shuffle and repeat, only from Spotify and only to your phone. Other players and browsers are ignored. It looks once a second and sends when something changes, and every 15 seconds while Spotify is open so the dock knows the PC is still on. While the app isn't on the phone's screen that is once a minute, to save its battery. The token is stored so that only your Windows account can read it. Like all macro pad traffic, messages cross your home network unencrypted.

**For your own scripts.** `POST /now-playing` with the `X-Auth-Token` header:

```
{"title":"Song","artist":"Artist","album":"Album","durationMs":200000,"positionMs":1000,"playing":true,"shuffle":false,"repeat":"off"}
```

`repeat` is `off`, `all` or `one`. Send `{"closed":true}` when the player closes. If the answer has `"cover":true`, the phone would like the picture: `POST /now-playing/cover` with `title`, `artist` and `image`, a JPEG or PNG in Base64. A message can have up to 64 KB.

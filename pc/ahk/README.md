# Macro pad

Sends keys from a macro pad on the PC to the dock.

1. Install [AutoHotkey v2](https://www.autohotkey.com).
2. On the phone, open Settings > Macro pad and turn on Remote control.
3. Copy the address and token shown there into the top of `companion_bridge.ahk`.
4. Run the script. For it to start with Windows, put a shortcut to it in the folder that `shell:startup` opens.

The keys F13 to F24 are set up as examples. Change them in the script.

**Over USB.** Run `pc/scripts/setup_usb.bat` and use `127.0.0.1` as the address.

**Test without a macro pad:**

```
pc\scripts\test_command_bridge.ps1 -Ip 192.168.1.42 -Token <token> -Action play_pause
```

Actions: `play_pause`, `next`, `previous`, `like`, `shuffle`, `repeat`, `volume_up`, `volume_down`, `set_volume`, `wake`, `navigate`, `toggle_charge_limit` and `set_brightness`.

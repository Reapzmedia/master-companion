#Requires AutoHotkey v2.0

; Master Companion: sends macro pad keys to the dock.

; The phone's address, from Settings > Macro pad. Over USB, run setup_usb.bat and use 127.0.0.1.
global ANDROID_IP := "192.168.1.42"
global ANDROID_PORT := 8420
; Also from Settings > Macro pad. Commands are refused without it.
global AUTH_TOKEN := "PASTE-TOKEN-HERE"

; Keys. Most macro pads can send F13 to F24. To see what a key sends, open this script's window
; from the tray and choose View > Key history.
F13::SendCommand("toggle_charge_limit")
F14::SendCommand("navigate", '{"page":"music"}')
F15::SendCommand("navigate", '{"page":"home"}')
F16::SendCommand("wake")
F17::SendCommand("like")
F18::SendCommand("navigate", '{"page":"power"}')
F19::SendCommand("play_pause")
F20::SendCommand("next")
F21::SendCommand("previous")
F22::SendCommand("set_brightness", '{"value":40}')
F23::SendCommand("set_brightness", '{"value":-1}') ; -1 is automatic
F24::SendCommand("navigate", '{"page":"settings"}')

; Volume knob. Change the keys to what yours sends.
; ^!WheelUp::SendCommand("volume_up", '{"step":5}')
; ^!WheelDown::SendCommand("volume_down", '{"step":5}')

SendCommand(action, paramsJson := "{}") {
    url := "http://" ANDROID_IP ":" ANDROID_PORT "/command"
    body := '{"action":"' action '","params":' paramsJson '}'

    try {
        http := ComObject("WinHttp.WinHttpRequest.5.1")
        http.Open("POST", url, true) ; Asynchronous request for zero UI lag
        http.SetRequestHeader("Content-Type", "application/json")
        http.SetRequestHeader("X-Auth-Token", AUTH_TOKEN)
        http.SetTimeouts(2000, 2000, 2000, 2000) ; 2s timeout
        http.Send(body)
        http.WaitForResponse(2)

        if (http.Status == 200) {
            if InStr(http.ResponseText, '"error"') {
                ToolTip(RegExReplace(http.ResponseText, '.*"message":"([^"]*)".*', "$1"), , , 2)
                SetTimer(() => ToolTip(, , , 2), -3000)
            }
        } else if (http.Status == 401) {
            ToolTip("⚠ Auth failed — check token in AHK script", , , 2)
            SetTimer(() => ToolTip(, , , 2), -3000)
        } else {
            ToolTip("⚠ Command failed: " http.Status, , , 2)
            SetTimer(() => ToolTip(, , , 2), -2000)
        }
    } catch as e {
        ToolTip("❌ Connection error: " e.Message "`nTarget: " ANDROID_IP ":" ANDROID_PORT, , , 2)
        SetTimer(() => ToolTip(, , , 2), -3000)
    }
}

CheckConnection() {
    url := "http://" ANDROID_IP ":" ANDROID_PORT "/ping"
    try {
        http := ComObject("WinHttp.WinHttpRequest.5.1")
        http.Open("GET", url, true)
        http.SetTimeouts(2000, 2000, 2000, 2000)
        http.Send()
        http.WaitForResponse(2)
        if (http.Status == 200) {
            ToolTip("✅ Connected to Master Companion (" ANDROID_IP ")", , , 1)
        } else {
            ToolTip("⚠ Master Companion responded with status: " http.Status, , , 1)
        }
    } catch {
        ToolTip("❌ Master Companion offline at " ANDROID_IP ":" ANDROID_PORT, , , 1)
    }
    SetTimer(() => ToolTip(, , , 1), -4000)
}

; Run health check on script startup
CheckConnection()

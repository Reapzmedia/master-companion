@echo off
rem Lets the macro pad reach the dock over USB, without Wi-Fi.
rem "forward" sends a port on this PC to the phone. ("reverse" would do the opposite.)
where adb >nul 2>nul || (echo adb was not found. Install Android platform-tools and add it to PATH. & pause & exit /b 1)
adb forward tcp:8420 tcp:8420 || (echo No phone found. Turn on USB debugging and accept the prompt on the phone. & pause & exit /b 1)
echo Done. Set ANDROID_IP to 127.0.0.1 in companion_bridge.ahk. Run this again after replugging the cable.
pause

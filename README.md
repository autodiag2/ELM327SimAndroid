<h1 align="left">
  <img src="media/logo/logo.png" alt="ELM327 Emulator Android" width="150" valign="middle">
  ELM327 Emulator Android
</h1>

[![CI](https://github.com/autodiag2/ELM327SimAndroid/actions/workflows/release.yml/badge.svg?event=push)](https://github.com/autodiag2/ELM327SimAndroid/actions)
[![License](https://img.shields.io/github/license/autodiag2/ELM327SimAndroid)](https://github.com/autodiag2/ELM327SimAndroid/blob/main/LICENSE)
[![Release](https://img.shields.io/github/v/release/autodiag2/ELM327SimAndroid)](https://github.com/autodiag2/ELM327SimAndroid/releases)
![Downloads](https://img.shields.io/github/downloads/autodiag2/ELM327SimAndroid/total)
![com.github.autodiag2.elm327emu-compat.apk](https://img.shields.io/badge/App%20compat-4.4.2%2B%20(API%2019%2B)-3DDC84?logo=android&logoColor=white)
![com.github.autodiag2.elm327emu-lite.apk](https://img.shields.io/badge/App%20lite-5.1%2B%20(API%2022%2B)-3DDC84?logo=android&logoColor=white)
![com.github.autodiag2.elm327emu-full.apk](https://img.shields.io/badge/App%20full-7.0%2B%20(API%2024%2B)-478CBF?logo=godot-engine&logoColor=white)  

Android app to simulate, emulate an ELM327 (Wifi, Bluetooth BLE, Bluetooth) connected to a car (0-n ECUs) for testing OBD-II, UDS applications.  
You can plug in or plug out ECUs of simulation, change default protocol, inspect logs, share your config with other devs.  
Turn your phone into a virtual car with ELM327 connected.  
For user guide check the [wiki](https://github.com/autodiag2/ELM327SimAndroid/wiki)

<table>
  <tr>
    <td width="50%"><img src="https://raw.githubusercontent.com/autodiag2/ELM327SimAndroid/main/media/main.png"></td>
    <td width="50%"><img src="https://raw.githubusercontent.com/autodiag2/ELM327SimAndroid/main/media/side.png"></td>
  </tr>
  <tr>
    <td width="50%"><img src="https://raw.githubusercontent.com/autodiag2/ELM327SimAndroid/main/media/settings.png"></td>
    <td width="50%"><img src="https://raw.githubusercontent.com/autodiag2/ELM327SimAndroid/main/media/log.png"></td>
  </tr>
  <tr>
    <td width="50%"><img src="https://raw.githubusercontent.com/autodiag2/ELM327SimAndroid/main/media/godot.png"></td>
  </tr>
</table>

## Use cases
Test your scantool software before going into production ? Use of custom script to implement the wanted vehicle behaviour.  
Curious about how your scantool works ?    
Go more deeper with a playable virtual car linked to the virtual ELM327, Test fuel consumption, evaluate dyno test and much more !

## Download
Available with [releases](https://github.com/autodiag2/ELM327SimAndroid/releases/) or from [fdroid](https://f-droid.org/fr/packages/com.github.autodiag2.elm327emu/).
<br />
[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on-en.png" width="250">](https://f-droid.org/fr/packages/com.github.autodiag2.elm327emu/)

**Compatibility**: The standard edition supports Android 5.1 (API 22) and newer. The Godot edition requires Android 7.0 (API 24) or later. The `compat` edition supports Android 4.4 (API 19) and newer. It omits Godot and disables BLE peripheral mode on devices below Android 5.0. Classic Bluetooth and network connections remain available.

## Dev
Retrieve the app
```bash
git clone --depth=1 https://github.com/autodiag2/ELM327SimAndroid/ && \
 cd ELM327SimAndroid && \
 git submodule update --init --recursive --depth=1
```
Compile the app
```bash
./gradlew assembleDebug
```
**Note:** this app need ndk to build

### Android 4.4 compatibility build

Install NDK `25.2.9519653` (r25c) in the Android SDK, then run

```bash
./gradlew assembleCompatDebug
```

The APK is written under `app/build/outputs/apk/compat/debug/`. The edition has the application ID `com.github.autodiag2.elm327emu.compat`, so it can be installed alongside the other editions. To use an NDK installed outside the SDK, pass `-PcompatNdkPath=/path/to/ndk/25.2.9519653`.

The legacy NDK is selected for compat and aggregate builds. Modern-only builds use the existing NDK version. Compat drawable fallbacks can be regenerated with `python3 devscript/generate_kitkat_drawables.py` when `rsvg-convert` is installed.

## Contributing
This app is open to contributions, also if you want to help the app to grow you can participate to internal tests for google play (send a mail at autodiag@netcourrier.com with your google account mail).  
It is free and open source and will remain forever.

## Credits
 - [Godot-Advanced-Vehicle](https://github.com/Dechode/Godot-Advanced-Vehicle) for the car sim view
 - TPMS support:
   - [pankajsammal/jktyre_treel_esp32_oled](https://github.com/pankajsammal/jktyre_treel_esp32_oled)
   - [andi38/TPMS](https://github.com/andi38/TPMS)
   - [ra6070/BLE-TPMS](https://github.com/ra6070/BLE-TPMS)
   - [anufryieu/tesla-tpms-ble](https://github.com/anufryieu/tesla-tpms-ble)
   - [bkbilly/tpms_ble](https://github.com/bkbilly/tpms_ble)
   - [VincentMasselis/TPMS-advanced](https://github.com/VincentMasselis/TPMS-advanced)

# Release, Play Internal App Sharing & On-Car Guide

## 1. Create a release keystore (one-time)

Keystore files (`*.jks`, `*.keystore`) and `keystore.properties` are gitignored. Generate a keystore locally using JDK 17 `keytool`:

```powershell
& "C:\Program Files\Java\jdk-17\bin\keytool.exe" -genkeypair -v `
  -keystore release.jks -alias hybriddash `
  -keyalg RSA -keysize 2048 -validity 10000
```

Copy `keystore.properties.example` to `keystore.properties` and enter your passwords:

```properties
storeFile=release.jks
storePassword=<your-store-password>
keyAlias=hybriddash
keyPassword=<your-key-password>
```

Alternatively, pass `HYBRIDDASH_KEYSTORE_PATH`, `HYBRIDDASH_KEYSTORE_PASSWORD`, `HYBRIDDASH_KEY_ALIAS`, and `HYBRIDDASH_KEY_PASSWORD` as environment variables.

> Keep `release.jks` backed up safely outside the repo; Play Internal App Sharing and Play tracks require consistent signing for upgrades.

## 2. Finalize `applicationId` before the first Play upload

The default `applicationId` in `app/build.gradle.kts` is `com.tomwi.hybriddash` (`com.tomwi.hybriddash.pub` for `public`).
Once you upload the first AAB to Google Play, the package name cannot be changed. Before that first upload, either edit `applicationId` in `app/build.gradle.kts` or pass `-PhybridDashAppId=<your.package.name>` when building.

## 3. Build release AAB and APK

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:ANDROID_HOME = 'C:\Users\Tom\AppData\Local\Android\Sdk'
.\gradlew.bat :app:bundlePersonalRelease :app:assemblePersonalRelease :app:assemblePublicRelease --no-daemon
```

Outputs:
- `app/build/outputs/bundle/personalRelease/app-personal-release.aab` (upload to Play Internal App Sharing)
- `app/build/outputs/apk/personal/release/` (APK for local checks)
- `app/build/outputs/apk/public/release/` (non-Auto APK)

If `keystore.properties` (and `HYBRIDDASH_KEYSTORE_*` env vars) are absent, Gradle produces unsigned release artifacts (`*-unsigned.apk`) cleanly without failing.

To publish APKs to GitHub Releases for the in-app **Adapter -> App Updates (GitHub)** auto-updater (using `gh` CLI), run `.\publish-release.bat` (defaults to current `versionName` and uploads `app-public-debug.apk` + `app-personal-debug.apk`).

## 4. Distribute for stock Android Auto (Play Internal App Sharing)

Stock Android Auto rejects sideloaded apps unless installed via Google Play or with Android Auto **Developer Settings -> Unknown Sources** enabled. Using **Google Play Internal App Sharing** avoids Developer Mode:

1. In Google Play Console, enable **Internal App Sharing** and add your Google account to the authorized uploaders/testers list.
2. Upload `app/build/outputs/bundle/personalRelease/app-personal-release.aab`.
3. Open the generated sharing link on your phone and install `HybridDash`.

## 5. Desktop Head Unit (DHU) setup (optional local Auto emulator check)

`extras;google;auto` is not pre-installed in the SDK on this machine. To test Android Auto locally on Windows:

1. Open Android Studio -> **SDK Manager** -> **SDK Tools** -> install **Android Auto Desktop Head Unit Emulator** (`extras;google;auto`).
2. Start a phone emulator (`.\run-emulator.bat`) or connect your phone via USB, enable **Unknown sources** + **Start head unit server** inside Android Auto Developer Settings, then run:
   ```powershell
   .\run-dhu.bat                      # 1280x720 Corolla widescreen preset (default)
   .\run-dhu.bat -Preset standard     # 800x480 head unit
   .\run-dhu.bat -Preset ultrawide    # 1920x1080 w/ vertical margins
   .\run-dhu.bat -Install             # Build personalDebug, install, forward tcp:5277, launch DHU
   ```
   Pass `-Serial <device-id>` when multiple adb devices are connected, or edit the `.ini` presets under `tools/dhu/`.
3. Verify the action strip (`Drive`/`Thermal` + `Reconnect`), split-screen vs. widescreen resize (`onStableAreaChanged`), and day/night theme switch.

## 6. First in-car verification checklist

1. Turn the Corolla to **READY** and pair the **OBDLink LX** in Android Bluetooth settings.
2. Open `HybridDash` -> **Adapter** tab -> grant **Bluetooth** and **Notifications** permissions -> **Choose adapter** -> select the OBDLink LX -> set Source to **OBD Adapter** -> **Reconnect / Start**.
3. Confirm status shows `ADAPTER (LIVE)` at `~13-14 req/s` (`0 disabled` after initial cycle).
4. Plug the phone into the car's Android Auto head unit and verify:
   - Speed, ICE kW (BSFC color), HV kW, SOC %, Brake Coach live state + 5 history bars, Warm-up stage, and bottom strip update smoothly without blocking touch or dimming.
   - Switching to **Thermal** shows Coolant, Engine Oil, Transaxle Oil, MG2/Gen Inverter, HV Battery Max/Min, HV Fan, and `12 V` (`~14.2-14.4 V` READY).
   - Completing the drive stores a trip under **Trips** and **Export CSV** / **Export JSON** shares cleanly.

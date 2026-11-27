# HybridDash

Android telemetry app for a 2022 Toyota Corolla Hybrid 2.0L with an Android Auto dashboard.
Plan & calibration: `docs/PLAN.md` | Agent handoff: `docs/HANDOFF.md` | Release & car guide: `docs/RELEASE.md`.

## Layout
- `core/`: pure Kotlin/JVM (OBD profile, protocol, polling, domain, simulator, real-drive replay). No Android imports.
- `app/`: Android app. Flavors `personal` (Android Auto) and `public` (no car code).
- `reference/obdb/`: OBDb signalset snapshots. `tools/build_profile.py` generates
  `core/src/main/resources/profiles/corolla_2022_20l.json` from them. Edit the script, not the JSON.
- `tools/build_replay.py`: builds `core/src/main/resources/replays/corolla_2022_drive.jsonl` from `reference/captures/`.

## Commands
- Core tests: `./gradlew :core:test`
- Everything: `./gradlew :core:test :app:testPersonalDebugUnitTest :app:testPublicDebugUnitTest :app:assemblePersonalDebug :app:assemblePublicDebug`
- Regenerate profile: `python tools/build_profile.py`
- Laptop probe tests: `python -m unittest discover -s tools -p "test_*.py" -v` (see `docs/LAPTOP_PROBE.md` for running on the car)
- Emulator: `$LOCALAPPDATA/Android/Sdk/emulator/emulator -avd Medium_Phone_API_36.1 -no-skin`;
  adb is at `$LOCALAPPDATA/Android/Sdk/platform-tools/adb` (not on PATH).

## Rules
- The app is read-only on the vehicle bus. Only services 01, 09, 21, 22 (`ObdSafety`). Never add
  write, routine, security or session services without the owner's explicit request.
- New signals go in the profile with a `role`; do not hardcode PIDs in Kotlin.
- Anything not captured on a MY2022 car is `sibling_tested` or `unverified` until the probe confirms it.

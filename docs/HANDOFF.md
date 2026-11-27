# HybridDash: Agent Handoff

**Read first:** this file, then [`docs/PLAN.md`](PLAN.md), [`docs/RELEASE.md`](RELEASE.md), [`docs/LAPTOP_PROBE.md`](LAPTOP_PROBE.md), and [`AGENTS.md`](../AGENTS.md).

## 1. Current Repository & Environment State

- **Repository:** `https://github.com/Pixelplanet/hybrid-dash` on branch `main` (local workspace `c:\Projects\Hybrid-dash`).
- **Status as of 2026-11-27:** Phases 1–4 and Phase 5 packaging/signing scaffolding are implemented, tested, and pushed (`ccaed08` before this doc update).
- **Verified passing before push (`ccaed08`):**
  - `python -m unittest discover -s tools -p "test_*.py" -v`: **20/20 passed**.
  - `.\gradlew.bat :core:test :app:testPersonalDebugUnitTest :app:testPublicDebugUnitTest :app:assemblePersonalDebug :app:assemblePublicDebug --no-daemon`: **BUILD SUCCESSFUL**.
  - Phase 5 release tasks (`:app:bundlePersonalRelease`, `:app:assemblePersonalRelease`, `:app:assemblePublicRelease`, Lint Vital) verified earlier (`e2f27f7`).
  - Live `Medium_Phone_API_36.1` emulator verified all 4 phone tabs (`Dash`, `Thermal`, `Trips`, `Adapter`), dark-mode contrast, `Wide 16:9` / `Split 1:1` Auto canvas preview, SQLite trip persistence, and live `MY2022 Drive Replay`.
- **Windows Toolchain Notes:**
  - OS is Windows 11 with **PowerShell 5.1** (`&&` is unsupported; chain commands with `; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }`).
  - **JDK 17** is at `C:\Program Files\Java\jdk-17` — always set `$env:JAVA_HOME='C:\Program Files\Java\jdk-17'` before running Gradle. Avoid invoking bare `java` on PATH (`javapath\java.EXE` can hang).
  - **Android SDK** is at `C:\Users\Tom\AppData\Local\Android\Sdk` (AGP 8.13.0, Kotlin 2.2.20, Gradle 8.14.3, `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, `androidx.car.app` 1.7.0). `adb` and `emulator` are not on PATH.
  - **Emulator launch tip:** `Medium_Phone_API_36.1` with default skin opens taller than laptop DPI bounds; launch with `-no-skin` (`"$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd Medium_Phone_API_36.1 -no-skin`) or press `Win + Left` after launching.
  - **Missing SDK extra:** Google's Desktop Head Unit (`extras;google;auto`) is **not** installed yet; install via Android Studio SDK Manager -> *Android Auto Desktop Head Unit Emulator*.

## 2. Owner & Target Vehicle Context

| Topic | Decision / Measured Fact |
| --- | --- |
| Vehicle | **2022 Toyota Corolla Hybrid 2.0L**, E210, **M20A-FXS**, **NiMH** HV pack, VIN `SB1Z53BE00E096108` |
| Adapter | **OBDLink LX** (`STN1155 V5.6.15`), Bluetooth Classic SPP only (no BLE) |
| Application ID / Name | `com.tomwi.hybriddash` / `HybridDash` are placeholders; **must be finalized before the first Google Play upload** |
| Distribution | Personal use via **Google Play Internal App Sharing** (side-steps public Play Store `NAVIGATION` template review while allowing stock Android Auto to load the app) |
| Default Data Source | `ObdSettings` defaults to `DataSource.SIMULATOR` on fresh install; user can switch to `MY2022 Drive Replay` or `OBD Adapter` on the `Adapter` tab |

## 3. Verified Real-Car Protocol & Calibration Findings (2026-11-26)

Full laptop captures live in `reference/captures/` (`probe-profile-20261126-183831.json`, `probe-all-20261126-184241.json`, `probe-dcdc-*`, `log-20261126-185446.csv`, `log-20261126-191131.csv` + `.raw.jsonl`):

- **Mode 01 addressing:** Physical `7E0`/`7E2` return `NO DATA` on this car. Functional header **`7DF`** answers all **13** baseline Mode 01 PIDs (`7E8`, `7EA`, `7EE`). `ElmClient` clears `ATCRA` when targeting `7DF`.
- **HV current sign (`7DF 019A` & `7D2 221F9A`):** Confirmed **`+` = discharge** (up to `+115.2 A`), **`-` = regen/charge** (down to `-100.8 A`). Both commands agree within `~0.02 V` / `~0.4 A`.
- **Enhanced PIDs (`28/35` profile PIDs + `120` sibling PIDs answered):**
  - **Brake Coach:** `7B0 2107` returned NRC `0x12` (dropped). Replaced by `7B0 21A3` (`SLA`/`SLR`/`SSC`/`SCC` brake solenoid currents in mA) + `7B0 2158` (`REGEN_COOPERATION`) + `7B0 211F` (`STOP_LIGHT`). Friction blending raises `SLA` (`45–67 mA`) and `SLR` (`127 mA`) vs. pure regen (`SLA = 0`, `SLR = 35–36 mA`).
  - **HV battery temps:** `747` ECU is absent (`NO DATA`). `7D2 221814` returns 3 HV pack thermistors (6 bytes, 3x 16-bit BE). OBDb listed Fahrenheit and 8-bit sensor 2; `tools/build_profile.py` converts all 3 to Celsius (`1.9–19.0 °C` observed in captures).
  - **12 V / DC-DC:** MY2025 DC-DC PIDs (`7D2 22111C..111F`) returned NRC `0x31`. DC-DC state uses `7D2 221076` (`READY_STATE`), `7DF 0142` (`14.21–14.40 V` READY vs `10.36 V` IG-ON), and `7D2 2215F7` (`+1.7–1.8 A` charging READY vs `-56.25 A` IG-ON).
  - **Peak output & BSFC:** Drive #2 reached **`128.61 kW` ICE at `6000 RPM`**, **`143.27 kW` combined (`ICE + HV`)**, `MG2` up to `13,024 RPM`, steady cruise BSFC `p50 = 223.9–226.9 g/kWh` (`225 / 235 / 245 g/kWh` color bands).
  - **Sustained poll rate:** OBDLink LX sustained **`13.4–14.3 req/s`** with `0` reconnects and `0` dropped PIDs across `1,316` drive cycles.

## 4. Codebase Map

### `:core` (`core/src/main/kotlin/com/tomwi/hybriddash/core/` — Pure Kotlin/JVM, zero Android imports)
- `obd/signals/`: `VehicleProfile.kt` (`SignalRole`, `PollTier`, `Confidence`, JSON loader), `SignalCodec.kt` (OBDb v3 bit codec).
- `obd/protocol/`: `ElmClient.kt` (`ObdSafety` read-only whitelist, `ATZ`/`STI`/`ATSP6->ATSP0` init, `ATST0A`, `ATRV`, `7DF` `ATCRA` clear, explicit ISO-TP flow-control rescue), `ElmResponseParser.kt` (ISO-TP multi-frame reassembly).
- `obd/polling/`: `PollingScheduler.kt` (FAST/MEDIUM/SLOW/ON_DEMAND tiers, Mode 01 & UDS batching, 3-miss auto-disable).
- `obd/sim/`:
  - `DriveSimulator.kt` & `MockElmAdapter.kt`: synthetic city/highway drive covering every `SignalRole`.
  - `ReplayElmAdapter.kt`: replays real captured MY2022 drive frames from `core/src/main/resources/replays/corolla_2022_drive.jsonl` (`535` frames, `855.0 s`, `33/33` commands).
  - `SyntheticGpsTrack.kt`: offline GPS track generator synchronized to OBD speed (computes lat/lon/alt + `obdSpeed / 1.035` GPS speed for testing maps/speed delta offline).
- `domain/`:
  - `model/HybridTelemetryState.kt`: `HybridTelemetryState`, `GpsFix`, `Temperatures`, `WarmupStage`, `BrakeState`, `BsfcBand`, `BrakeEvent`.
  - `calculator/Calculators.kt`: `PowerCalculator`, `BsfcCalculator`, `FuelCalculator`, `EfficiencyCalculator` (`43.0 kJ/g` EN228 gasoline LHV -> instant ICE thermal efficiency & instant hybrid efficiency).
  - `calculator/BrakeCoachAnalyzer.kt`, `WarmupStageDetector.kt`.
  - `TelemetryAssembler.kt`: signal assembly + energy integrals (`regenBrakeWh` during braking/coasting vs `engineChargeWh` during stationary/throttle charging + `hvDischargeWh`), trip-average ICE thermal efficiency (`tripIceThermalEffPct`), trip-average Hybrid System thermal efficiency (`tripHybridThermalEffPct` crediting net stored recovery), and OBD-vs-GPS `speedDeltaKmh`.
  - `TelemetrySession.kt`: connection/reconnect loop taking an optional `gpsProvider: (Double?, Long) -> GpsFix?`.
  - `repository/TelemetryRepository.kt`: thread-safe `StateFlow<HybridTelemetryState>` holder.

### `:app` (`app/src/`)
- `main/kotlin/com/tomwi/hybriddash/HybridApp.kt`: holds `TelemetryRepository`, `ObdSettings`, `TripDatabase`; `ensureSessionRunning()`, `restartSession()`, `stopSession()`.
- `main/kotlin/com/tomwi/hybriddash/obd/`:
  - `BluetoothClassicTransport.kt` (SPP RFCOMM on `Dispatchers.IO`).
  - `GpsTracker.kt` (`LocationManager` wrapper keeping <= 10 s fixes).
  - `ObdForegroundService.kt` (`connectedDevice|location` foreground service running `TelemetrySession`, `GpsTracker` / `SyntheticGpsTrack`, and `TripRecorder`; only activates foreground flags for permissions actually granted).
  - `ObdSettings.kt` (`DataSource.REPLAY|SIMULATOR|ADAPTER`, bonded adapter picker state, runtime permission helpers).
- `main/kotlin/com/tomwi/hybriddash/data/`:
  - `TripDatabase.kt`: SQLite WAL DB (`DB_VERSION = 2`, v1->v2 `ALTER TABLE` migration) storing `trips`, 1 Hz `samples` (with GPS coords/altitude/GPS speed, ICE/Hybrid efficiencies, `regen_brake_wh`, `engine_charge_wh`), and `brake_events`, plus CSV and JSON `FileProvider` export (`main/res/xml/file_paths.xml`).
  - `TripRecorder.kt`: logs 1 Hz samples + brake events, keeping trips open across brief `LinkState.ERROR` reconnects.
- `main/kotlin/com/tomwi/hybriddash/render/TelemetryCanvasRenderer.kt`: shared Canvas renderer for Auto and Phone preview with `LayoutMode.WIDE` and `LayoutMode.COMPACT` (split-screen/narrow). Efficiency-first Drive center stack (hero ICE efficiency % / EV, `AVG % · SYS %`, `REGEN Wh` vs `ENG->HV Wh`, compact OBD/GPS speed + RPM/warmup) alongside `ICE`/`HV`/`SOC` bars and Brake Coach.
- `main/kotlin/com/tomwi/hybriddash/ui/TripInspectorDialog.kt`: full-screen interactive GPS route map (`Speed`, `Power / EV`, `ICE η %`, `Brake` coloring; tap/drag on route + timeline `Slider` scrubber + full per-sample telemetry cards).
- `main/kotlin/com/tomwi/hybriddash/MainActivity.kt`: 4-tab Material 3 dark UI (`Dash`, `Thermal`, `Trips` + `Map`/`CSV`/`JSON`/`Delete`, `Adapter` + source chips & permissions).
- `personal/kotlin/com/tomwi/hybriddash/auto/HybridCarAppService.kt`: Android Auto `CarAppService` (`NAVIGATION` category, `NavigationTemplate` with `"Thermal"`/`"Drive"` + `"Reconnect"` text actions, collects `repository.state`, handles `onStableAreaChanged`, `onVisibleAreaChanged`, `onCarConfigurationChanged`). `public` flavor excludes this folder completely.

### `tools/`
- `build_profile.py`: generates `core/src/main/resources/profiles/corolla_2022_20l.json` from `reference/obdb/*.json`. **Edit this script, never the JSON.**
- `build_replay.py`: converts captured car logs into `core/src/main/resources/replays/corolla_2022_drive.jsonl`.
- `probe_car.py`, `analyze_captures.py`, `test_probe_car.py`: Windows serial laptop OBD probe/logger + analyzer + 20 unit tests.

## 5. Open Items & Likely Next Tasks

1. **Owner-driven feature & UI iteration:**
   - Further dashboard layout tweaks, Trip Map enhancements (e.g., pinch-zoom/pan, offline tile background or elevation/efficiency chart next to the map), or setting `MY2022 Drive Replay` / `OBD Adapter` preferences once tested in-car.
2. **TPMS tire pressures (open investigation):**
   - Owner's **Tire Assistant** app reads live tire pressures over the exact same OBDLink LX on this car, while OBDb `750` (`ATCEA2A`) commands (`221005`, `221004`, `222021`, `2130`, `2116`, `2115`) and non-`ATCEA` variants returned `NO DATA` even with `ATST64` and open `ATCRA`. Still needs CAN header / framing / formula identification.
3. **Cold-start warm-up (< 40 °C):**
   - Both real captures started at `50–57 °C` coolant; capture a true cold start to tune S1a/S1b/S2 transition thresholds in `WarmupStageDetector.kt`.
4. **Desktop Head Unit (DHU) check:**
   - Install `extras;google;auto` + `cmdline-tools` in Android Studio SDK Manager, then verify the live Android Auto screen on DHU (see `docs/RELEASE.md`).
5. **Release signing & Play Internal App Sharing:**
   - Confirm final `applicationId` and `app_name` with the owner, generate `release.jks` + `keystore.properties` (from `keystore.properties.example`), build `:app:bundlePersonalRelease`, and upload to Internal App Sharing (`docs/RELEASE.md`).
6. **Minor cleanup:**
   - Suppress `@Deprecated` override warning on `onStatusChanged` in `GpsTracker.kt` (`@Suppress("OVERRIDE_DEPRECATION")`).

## 6. Rules That Must Not Be Broken

- **Strictly read-only vehicle bus access:** `ObdSafety` permits services `01`, `09`, `21`, `22` only (and allowed AT/ST setup commands). Never add write, session control (`10`), security access (`27`), routine (`31`), tester-present (`3E`), or actuator/discharge commands without explicit owner instruction, and never brute-force unknown PIDs.
- **No hardcoded PIDs in Kotlin:** All signals belong in `tools/build_profile.py` mapped to `SignalRole`.
- **Keep keystores/passwords gitignored:** `.gitignore` excludes `*.jks`, `*.keystore`, and `keystore.properties`.
- **Preserve OBDb attribution (`CC-BY-SA-4.0`)** in `reference/obdb/` and the generated profile.

# HybridDash: Agent Handoff

**Read first:** this file, then [`docs/PLAN.md`](PLAN.md), [`docs/RELEASE.md`](RELEASE.md), [`docs/LAPTOP_PROBE.md`](LAPTOP_PROBE.md), and [`AGENTS.md`](../AGENTS.md).

## 1. Current Repository & Environment State

- **Repository:** `https://github.com/Pixelplanet/hybrid-dash` (public) on branch `main` (`v0.5.0`, `versionCode = 5`).
- **Status as of 2026-12-04:**
  - Verified MY2022 live 4-tire TPMS (`750:2A 21 30` pressure `bar`, `21 16` temperature `°C`, `21 32` warning threshold `1.91 bar`, plus 4th sensor ID `21 0F`) via automatic per-command `ATCEA`/`ATTA` switching in `ElmClient`.
  - Archived Dec 4 missing-PID, TPMS-discovery, and 18.54 km GPS drive captures in `reference/captures/`; bundled gzipped Dec 4 drive in `res/raw/recorded_drive_20261204.gz` for offline **Recorded Drive (Dec 4 + GPS)** playback (`DataSource.RECORDED_DRIVE`) and 1-tap `Load Dec 4 Drive` restore in **Trips** (default remains `DataSource.ADAPTER`).
  - `CaptureTab` mirrors `capture-*.json` reports into shared `Documents/HybridDash/`, and `TripDatabase` (`DB_VERSION = 6`) logs TPMS pressures/temps alongside 1 Hz telemetry.
- **Windows Toolchain Notes:**
  - OS is Windows 11 with **PowerShell 5.1** (`&&` is unsupported; chain commands with `; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }`).
  - **JDK 17** is at `C:\Program Files\Java\jdk-17` — always set `$env:JAVA_HOME='C:\Program Files\Java\jdk-17'` before running Gradle. Avoid invoking bare `java` on PATH (`javapath\java.EXE` can hang).
  - **Android SDK** is at `C:\Users\tomwi\AppData\Local\Android\Sdk` (AGP 8.13.0, Kotlin 2.2.20, Gradle 8.14.3, `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, `androidx.car.app` 1.7.0). `adb` and `emulator` are not on PATH.
  - **Emulator / DHU:** `.\run-emulator.bat` boots `Medium_Phone_API_36.1 -no-skin`; `.\run-dhu.bat` forwards `tcp:5277` and launches Android Auto Desktop Head Unit.

## 2. Owner & Target Vehicle Context

| Topic | Decision / Measured Fact |
| --- | --- |
| Vehicle | **2022 Toyota Corolla Hybrid 2.0L**, E210, **M20A-FXS**, **NiMH** HV pack, VIN `SB1Z53BE00E096108` |
| Adapter | **OBDLink LX** (`STN1155 V5.6.15`), Bluetooth Classic SPP only (no BLE) |
| Application ID / Name | `com.tomwi.hybriddash` (`HybridDash Auto`) / `com.tomwi.hybriddash.pub` (`HybridDash Phone`) |
| Distribution | GitHub Releases (`.\publish-release.bat`) for APKs + **Google Play Internal App Sharing** for stock Android Auto |
| Data Source | Defaults to **`OBD Adapter`**; optional **`Recorded Drive (Dec 4 + GPS)`** replays the real 18.54 km GPS drive offline |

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
  - `ObdForegroundService.kt` (`connectedDevice|location` foreground service running `TelemetrySession`, `GpsTracker`, and `TripRecorder` against the selected Bluetooth adapter, or `RecordedDrivePlayer` offline without DB pollution).
  - `ObdSettings.kt` (`DataSource.ADAPTER | RECORDED_DRIVE`, bonded adapter picker, Drive Hero mode, optional GitHub token).
- `main/kotlin/com/tomwi/hybriddash/data/`:
  - `TripDatabase.kt`: SQLite WAL DB (`DB_VERSION = 6`) storing `trips` (incl. `odometer_start_km`/`odometer_end_km`), 1 Hz `samples` (incl. `tpms_p1..4`, `tpms_t1..4`), and `brake_events`, plus CSV/JSON export & deduplicating JSON import.
  - `TripBackupStore.kt`: MediaStore writer (`Documents/HybridDash/`, survives uninstalls) + `TripBackupCodec` (`kotlinx.serialization.json`).
  - `TripRecorder.kt`: logs 1 Hz samples + brake events, keeps trips open across brief `LinkState.ERROR` reconnects, and auto-backups finished trips to `Documents/HybridDash/`.
- `main/kotlin/com/tomwi/hybriddash/update/`:
  - `AppUpdater.kt`: checks GitHub Releases (`Pixelplanet/hybrid-dash`), downloads flavor-matching `.apk`, and invokes Android's package installer.
- `main/kotlin/com/tomwi/hybriddash/render/TelemetryCanvasRenderer.kt`: shared Canvas renderer for Auto and Phone preview (`WIDE` and `COMPACT`) including HV power-limit alerts and Thermal HV battery limits / `ΔV` / `R` / intake / fan + TPMS bar rows.
- `main/kotlin/com/tomwi/hybriddash/ui/`: `HvBatteryScreen.kt` (10-block / 180-cell matrix, animated cooling fan, `Win`/`Wout` envelope), `TpmsCard.kt` (4-tire pressures/temps/thresholds), `CaptureTab.kt` (mirrors JSON to `Documents/HybridDash/`), `TripInspectorDialog.kt`, `CockpitComponents.kt`.
- `main/kotlin/com/tomwi/hybriddash/MainActivity.kt`: 5-tab dark UI (`Dash`, `Health`, `Trips`, `Capture`, `Adapter` with prominent version badge & GitHub updater).
- `personal/kotlin/com/tomwi/hybriddash/auto/HybridCarAppService.kt`: Android Auto `CarAppService` (`HybridDash Auto`). `public` flavor (`HybridDash Phone`) excludes this folder completely.

### `tools/`
- `build_profile.py`: generates `core/src/main/resources/profiles/corolla_2022_20l.json` from `reference/obdb/*.json`. **Edit this script, never the JSON.**
- `build_replay.py`: converts captured car logs into `core/src/main/resources/replays/corolla_2022_drive.jsonl`.
- `probe_car.py`, `analyze_captures.py`, `test_probe_car.py`: Windows serial laptop OBD probe/logger + analyzer + 20 unit tests.

## 5. Open Items & Likely Next Tasks

1. **Cold-start warm-up (< 40 °C):**
   - Captures so far started at `50–67 °C` coolant; record a true cold start (`< 40 °C`) to tune S1a/S1b/S2 transition thresholds in `WarmupStageDetector.kt` and confirm HV cooling fan `22 1802` ramps above `0%`.
2. **Decode remaining `7D2 18xx` HV battery flags & Trip Map enhancements:**
   - Correlate `1800` / `1805` / `1817` / `1828` across higher/lower temperatures and add pinch-zoom/pan to Trip Map.
3. **Desktop Head Unit (DHU) check & Play Internal App Sharing:**
   - Verify Android Auto screen on DHU (`.\run-dhu.bat`) and upload `:app:bundlePersonalRelease` to Google Play Internal App Sharing (`docs/RELEASE.md`).

## 6. Rules That Must Not Be Broken

- **Strictly read-only vehicle bus access:** `ObdSafety` permits services `01`, `09`, `21`, `22` only (and allowed AT/ST setup commands). Never add write, session control (`10`), security access (`27`), routine (`31`), tester-present (`3E`), or actuator/discharge commands without explicit owner instruction, and never brute-force unknown PIDs.
- **No hardcoded PIDs in Kotlin:** All signals belong in `tools/build_profile.py` mapped to `SignalRole`.
- **Keep keystores/passwords gitignored:** `.gitignore` excludes `*.jks`, `*.keystore`, and `keystore.properties`.
- **Preserve OBDb attribution (`CC-BY-SA-4.0`)** in `reference/obdb/` and the generated profile.

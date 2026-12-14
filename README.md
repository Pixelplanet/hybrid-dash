# HybridDash

Real-time OBD-II telemetry dashboard, trip analyzer, and Android Auto companion built specifically for the **2022 Toyota Corolla Hybrid 2.0L (E210 / M20A-FXS, NiMH HV pack)** using a Bluetooth Classic ELM327 / STN adapter (tested with OBDLink LX).

> **Intended scope right now:** HybridDash is a vehicle-specific enthusiast telemetry, battery-health, and efficiency monitor designed for daily driving on a single car generation (MY2022 Corolla Hybrid 2.0L) while remaining **strictly read-only** on the OBD-II CAN bus.

---

## Screenshots (`v0.8.1`)

<table>
  <tr>
    <td align="center"><b>Dashboard — Cockpit</b></td>
    <td align="center"><b>HV Battery Pack &amp; TPMS</b></td>
    <td align="center"><b>Custom &amp; Advanced Tiles</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/cockpit.png" alt="Dashboard Cockpit" width="260" /></td>
    <td><img src="docs/screenshots/battery.png" alt="HV Battery Health and TPMS" width="260" /></td>
    <td><img src="docs/screenshots/custom-advanced.png" alt="Custom and Advanced Dashboard Tiles" width="260" /></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center"><b>Android Auto — Drive (Power Flow)</b></td>
    <td align="center"><b>Android Auto — Battery &amp; TPMS</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/auto-view.png" alt="Android Auto Drive View" width="420" /></td>
    <td><img src="docs/screenshots/auto-battery.png" alt="Android Auto Battery and TPMS View" width="420" /></td>
  </tr>
</table>

<p align="center">
  <b>Android Auto — Thermal &amp; Diagnostics</b><br />
  <img src="docs/screenshots/auto-thermal.png" alt="Android Auto Thermal View" width="540" />
</p>

---

## What It Can Do

### Live Hybrid Telemetry & Efficiency
- **Power-Split Visualization:** Live power flow between Engine (ICE), HV Battery, and Wheels (`EV`, `HYBRID_ASSIST`, `ICE_CHARGE`, `ICE_CRUISE`, `REGEN`, `IDLE`), including HV battery charge (`Win`) / discharge (`Wout`) power limits. Power-to-wheels arrows are gated off when parked (`P`), in neutral (`N`), or stationary without throttle.
- **Engine BSFC & Thermal Efficiency:** Instantaneous and trip brake-specific fuel consumption (`g/kWh` bands), ICE brake thermal efficiency, and hybrid powertrain efficiency (accounting for THS-II driveline transfer losses and parked charging).
- **Warm-Up & Fuel Tracking:** Engine warm-up stage detection (`S1A` → `S4`), `L/100km` / `L/h`, tilt/slosh-filtered tank level (`7C0 221022`), estimated range, and EV distance/time share.
- **Brake Coach:** Uses brake ECU solenoid currents (`SLA`/`SLR` on `7B0 21A3`), stop-light switch, and regen cooperation flag to distinguish pure regenerative braking from hydraulic friction blending.
- **12 V & DC-DC Monitoring:** Auxiliary bus voltage, battery post current (`7D2 2215F7`), 12 V wattage, READY/IG-ON state, and boost converter voltages (`VL`/`VH`).

### HV Battery Health & TPMS (`Health` Tab)
- **10-Block / 180-Cell NiMH Monitor:** Individual normalized block voltages (`B1`–`B10`), cell counts (`12c`/`24c`), voltage spread (`ΔV`), min/max block highlighting, per-block internal resistance (`mΩ`), pack thermistors, intake air temperature, cooling fan duty, and SOC operating window.
- **Live TPMS:** 4-wheel tire pressures (`bar`), tire temperatures (`°C`), and low-pressure warning alerts via extended CAN addressing (`750:2A`).

### Customizable Advanced Tiles, Trips & Tools
- **Custom & Advanced Page:** Reorderable and toggleable premade tiles (`Chassis & Steering` with 4-wheel speeds & G-forces, `Ignition & Misfires`, `D-4S Fuel, Cooling & VVT` with electric water pump & radiator fan, `GPF & Catalyst`, `HVAC`, and more).
- **Automatic Trip Logging & Map Replay:** Records 1 Hz trips locally in SQLite with automatic car-off pause/finalize, optional **Continue Trip** resumption across short stops, JSON/CSV export, and an interactive OpenStreetMap trip viewer (`Offline`/cached tiles, zoom & pan).
- **Offline Demo & Replay:** Includes an offline **Recorded Drive** playback option (using real M20A-FXS telemetry with anonymized synthetic GPS coordinates).
- **Read-Only PID Discovery (`Capture` Tab):** Preset sweeps for diagnostic extras, HV battery registers, TPMS Mode 21 discovery, 12 V/DC-DC snapshots, and read-only Body/Comfort register inspection, exporting JSON/CSV reports.
- **Android Auto & In-App Updates:** `personal` flavor renders a 3-column widescreen dashboard on Android Auto head units with hardware power-split graphics, **Battery Limits** (`Max Charge`/`Max Assist`), stacked **Energy Recovery** (Brake Regen vs. Engine Charge), **Efficiency & EV Share** (`ICE/Hybrid η`, `BSFC`), and **HV SOC & Brake Coach** cards, trip/fuel/temp summary strip, and three switchable views (**Drive**, **Battery & TPMS**, **Thermal**) plus an on-screen **Mode** (`Power Flow` / `Economy` / `Efficiency`) & **Reconnect** strip (with an interactive `Auto View` preview on phone); **Adapter -> App Updates** checks GitHub Releases for new APKs.

---

## What It Cannot Do (Current Limitations)

- **No ECU Writes, Coding, or DTC Clearing:** Enforced by [`ObdSafety`](core/src/main/kotlin/com/tomwi/hybriddash/core/obd/protocol/ElmClient.kt), only read-only diagnostic services (`01`, `09`, `21`, `22`) are ever permitted on the vehicle bus. HybridDash **cannot** clear Diagnostic Trouble Codes (DTCs), run bi-directional active tests, reset service reminders, or write dealer customization settings (e.g., key-fob remote window roll-up, lane-change blink count, door auto-lock rules, or chimes — tools like **Toyota Techstream** or **Carista** handle one-time ECU coding, while 1-tap auto window closing on every lock requires an aftermarket E210 door-harness module).
- **Built for MY2022 Corolla Hybrid 2.0L Only:** Signal scaling, ECUs, and polling schedules are calibrated against a 2022 European Toyota Corolla Hybrid 2.0L (`M20A-FXS`). Other TNGA Toyota/Lexus hybrids share many PIDs, but unverified vehicles/model years are not guaranteed to work cleanly.
- **No Physical Differential Torque Sensor:** Engine efficiency reflects crankshaft thermal output from ECU torque/RPM; hybrid powertrain efficiency uses a modeled driveline transfer factor (~94%) and blocks wheel work when stationary/parked.
- **Android Auto Sideloading:** Because Android Auto enforces Play Store package-source checks on stock phones, the `personal` flavor (`HybridDash Auto`) requires Android Auto Developer Mode / Unknown Sources enabled (or Google Play Internal App Sharing). The `public` flavor (`HybridDash Phone`) strips all `androidx.car.app` dependencies.
- **Adapter Hardware Dependency:** Requires a reliable Bluetooth Classic SPP adapter supporting fast ISO-TP multi-frame reassembly and extended CAN addressing (`ATCEA`/`ATTA`), such as an STN-based **OBDLink LX**. Cheap ELM327 v2.1 clones often fail multi-frame or `750:2A` TPMS requests.

---

## Safety & Privacy

- **Bus Safety:** Read-only service whitelist (`01`, `09`, `21`, `22`) validated in both the Android/Kotlin protocol client (`ObdSafety`) and the Python laptop probe tool. Capture/probe presets are disabled while moving.
- **Local-Only Data:** Recorded drives, GPS tracks, and capture logs stay on your device unless you manually export them. Personal trip logs are excluded via `.gitignore`, and the bundled offline demo drive uses anonymized synthetic GPS tracks.

---

## Project Layout & Building

- `core/` — Pure Kotlin/JVM OBD protocol, ISO-TP parser, polling scheduler, signal codec, domain calculators, and vehicle simulator (no Android dependencies).
- `app/` — Jetpack Compose phone UI, Android Auto CarApp service (`personal` flavor), foreground Bluetooth service, Room trip database, and OpenStreetMap inspector.
- `tools/` — Profile generator (`build_profile.py` from `reference/obdb/`), Python OBD probe/logger (`probe_car.py`), capture analyzer (`analyze_captures.py`), emulator/DHU launchers, and APK release script.
- `docs/` — [Signal Reference](docs/SIGNALS.md), [Architecture Plan](docs/PLAN.md), [Laptop Probe Guide](docs/LAPTOP_PROBE.md), [Release Guide](docs/RELEASE.md), and [Agent Handoff](docs/HANDOFF.md).

### Flavors & Commands
- **Flavors:**
  - `personal` (`com.tomwi.hybriddash`, **HybridDash Auto**) — Full phone dashboard + Android Auto head unit support.
  - `public` (`com.tomwi.hybriddash.pub`, **HybridDash Phone**) — Phone-only build with zero `androidx.car.app` dependencies.
- **Run unit tests & assemble both debug APKs:**
  ```powershell
  ./gradlew :core:test :app:testPublicDebugUnitTest :app:testPersonalDebugUnitTest :app:assemblePublicDebug :app:assemblePersonalDebug
  ```
- **Run Python probe tool unit tests:**
  ```powershell
  python -m unittest discover -s tools -p "test_*.py" -v
  ```
- **Regenerate vehicle signal profile (`tools/build_profile.py`):**
  ```powershell
  python tools/build_profile.py
  ```

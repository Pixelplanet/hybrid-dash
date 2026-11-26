# Phase 2.0: Laptop OBD Probe Runbook

This guide is for running the read-only OBD probe and calibration logger from a Windows laptop with the **OBDLink LX** before finishing the Android Bluetooth code.

- Read-only guarantee: `tools/probe_car.py` enforces the same service whitelist as `ObdSafety` (`01`, `09`, `21`, `22`) plus standard ELM/STN `AT` configuration commands. Never brute-force unknown PID ranges.
- All signal formulas are loaded from `core/src/main/resources/profiles/corolla_2022_20l.json` and `reference/obdb/*.json`.

## 1. Laptop Setup

```powershell
git clone https://github.com/Pixelplanet/hybrid-dash.git
cd hybrid-dash
python -m pip install -r tools/requirements-probe.txt
```

## 2. Pair the OBDLink LX on Windows

1. Park the car safely and switch it to **READY** (for the IG-on comparison later, see Step 3.3).
2. Plug the OBDLink LX into the OBD-II port and press the small Connect button on the LX so its Bluetooth LED blinks fast.
3. Pair **OBDLink LX** in Windows Settings > Bluetooth & devices.
4. Find the **Outgoing** Bluetooth COM port:
   - Run `python tools/probe_car.py --list-ports` (or check Windows "More Bluetooth settings" > COM Ports and pick the **Outgoing** port for OBDLink LX).

Replace `COM5` below with your outgoing COM port.

## 3. Capture Sequence (Parked)

Outputs default to `reference/captures/` and save incrementally after every 10 commands so a dropped connection loses nothing.

### 3.1 Smoke probe (`profile`)
Tests every command in `corolla_2022_20l.json` (plus alternate UDS ECU addresses `7E2` / `7E0`), Mode 01 supported-PID bitmaps, and VIN:

```powershell
python tools/probe_car.py --port COM5 --set profile --tag ready-profile
```

### 3.2 Full OBDb sibling probe (`all`)
Tests every deduplicated Mode 21/22 command across Corolla Hybrid, Lexus UX, and Toyota C-HR (including DC-DC candidates and alternate UDS ECUs):

```powershell
python tools/probe_car.py --port COM5 --set all --tag ready-all
```

### 3.3 DC-DC converter & 12 V battery comparison (`dcdc`)
Captures `7E0 0142` plus `7D2 22 111C..111F`, `15F7`, `15EE`, `15F8` (and `7E2` alternates) in three states to verify converter power/on-off behaviour:

1. Parked in **READY**, A/C and heavy 12 V loads **OFF**:
   ```powershell
   python tools/probe_car.py --port COM5 --set dcdc --tag ready-loads-off
   ```
2. Parked in **READY**, headlights + rear defroster + blower **ON**:
   ```powershell
   python tools/probe_car.py --port COM5 --set dcdc --tag ready-loads-on
   ```
3. **IG-ON (power button pressed twice without brake, NOT in READY)** so the DC-DC converter is off:
   ```powershell
   python tools/probe_car.py --port COM5 --set dcdc --tag ig-on-no-ready
   ```

### 3.4 Calibration logger (`--log`)
Run stationary first (stop with `Ctrl+C`). While logging, sequentially try:
1. Brake pedal released (~5 s), light press (~5 s), firm press (~5 s) -> establishes resting `BRAKE_PRESSURE_V` and stop-light polarity.
2. Accelerator gently pressed in P/D (or A/C off -> on) to force ICE start / HV charge & discharge -> confirms `01 9A` current sign convention.
3. Optional short drive **only with a passenger operating the laptop** (never operate the laptop while driving).

```powershell
python tools/probe_car.py --port COM5 --log --include-dcdc --tag stationary-cal
```

## 4. Laptop Agent Post-Capture Checklist

Once the JSON/CSV captures are saved under `reference/captures/`:

1. **Resolve the calibration items in `docs/PLAN.md`:**
   - **HV current sign (`7E2 019A`):** confirm positive = discharge, negative = charging/regen.
   - **Enhanced PIDs & alternate ECUs:** check which `7D2`/`7E2`, `7B0`, `7C0`, `700`/`7E0`, `747` commands answered vs. returned `NO DATA` / NRC, and whether any needed `explicit_rescue` flow control (`ATFCSH` / `ATFCSD 300000` / `ATFCSM1`).
   - **Brake pressure (`7B0 2107`):** record resting voltage with pedal released vs. pressed.
   - **`7D2 221069` unit:** compare against `7B0 2148` / `7D2 2210A1` if it answered.
   - **NiMH HV pack (`747 22182E` and `221814`):** inspect `data_hex` byte length to determine block count and scaling.
   - **DC-DC converter (`111C..111F`, `15F7`, `15EE`, `15F8`):** compare `ready-loads-off`, `ready-loads-on`, and `ig-on-no-ready`.
2. **Commit & push captures back to GitHub** (check `git status` first; `reference/captures/` is tracked):
   ```powershell
   git add reference/captures/
   git commit -m "Add MY2022 Corolla Hybrid 2.0L probe and calibration captures"
   git push origin main
   ```
3. Update `tools/build_profile.py`, `core/src/test/.../ObdDecodingTest.kt`, and `docs/PLAN.md` on the main dev machine (or in a follow-up commit).

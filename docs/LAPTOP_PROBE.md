# Phase 2.0: Laptop OBD Probe & Driving Capture Runbook

This guide covers the two-part capture session from a Windows laptop with the **OBDLink LX** before finishing the Android Bluetooth code:

1. **Part 1 (Parked / Interactive):** Scan & map every supported ECU and PID, check DC-DC behavior, and run quick stationary tests.
2. **Part 2 (Driving / Hands-Free):** Run an automatic, tiered, auto-reconnecting capture while driving to calibrate current sign, brake thresholds, regen units, BSFC, and warm-up stages.

- **Read-only guarantee:** `tools/probe_car.py` enforces the same service whitelist as `ObdSafety` (`01`, `09`, `21`, `22`) plus allowed ELM/STN `AT` commands. It never brute-forces unknown PIDs or sends writes/routines/sessions.
- **No internet required at the car:** All scripts, profile definitions, and OBDb signalsets are already local. Outputs save incrementally under `reference/captures/`.

---

## 0. Pair the OBDLink LX on Windows

1. Park the car safely and switch it to **READY**.
2. Plug the OBDLink LX into the OBD-II port and press the small **Connect** button on the LX so its Bluetooth LED blinks fast.
3. Pair **OBDLink LX** in Windows **Settings > Bluetooth & devices**.
4. Find the **Outgoing** Bluetooth COM port:
   ```powershell
   python tools/probe_car.py --list-ports
   ```
   Look for the port marked `Bluetooth SPP (likely Outgoing)` (or check **More Bluetooth settings > COM Ports** and use the **Outgoing** port).

Replace `COM5` below with your outgoing COM port.

---

## Part 1: Stationary Scan & Interactive Checks (Parked)

### 1.1 Smoke probe (`profile`)
Tests every command in `corolla_2022_20l.json` (plus alternate UDS ECU addresses `7E2` / `7E0`), Mode 01 supported-PID bitmaps, and VIN:

```powershell
python tools/probe_car.py --port COM5 --set profile --tag ready-profile
```

### 1.2 Full OBDb sibling probe (`all`)
Tests every deduplicated Mode 21/22 command across Corolla Hybrid, Lexus UX, and Toyota C-HR (including DC-DC candidates, flow-control rescue, and alternate UDS ECUs):

```powershell
python tools/probe_car.py --port COM5 --set all --tag ready-all
```

### 1.3 DC-DC converter & 12 V battery comparison (`dcdc`)
Captures `7E0 0142` plus `7D2 22 111C..111F`, `15F7`, `15EE`, `15F8` (and `7E2` alternates) in three parked states:

1. Parked in **READY**, A/C and heavy 12 V loads **OFF**:
   ```powershell
   python tools/probe_car.py --port COM5 --set dcdc --tag ready-loads-off
   ```
2. Parked in **READY**, headlights + rear defroster + blower **ON**:
   ```powershell
   python tools/probe_car.py --port COM5 --set dcdc --tag ready-loads-on
   ```
3. **IG-ON (press Power twice WITHOUT pressing brake, NOT in READY)** so the DC-DC converter is off:
   ```powershell
   python tools/probe_car.py --port COM5 --set dcdc --tag ig-on-no-ready
   ```

Switch back to **READY** before continuing.

### 1.4 Inspect parked results immediately (offline)
```powershell
python tools/analyze_captures.py
```
This prints what answered, which commands needed `explicit_rescue` flow control, the DC-DC comparison across the three states, and raw `747 22182E` / `221814` NiMH byte lengths.

### 1.5 Optional ad-hoc queries & quick stationary pedal/brake check
- Query any specific read-only PID (`HDR:RAX:SVCPID` or `HDR:RAX:SVCPID:EAX`):
  ```powershell
  python tools/probe_car.py --port COM5 --query 7D2:7DA:22111C 747:74F:22182E
  ```
- Optional 30–60 s stationary log (stop with `Ctrl+C`):
  - Cycle brake pedal: released (~5 s), light press (~5 s), firm press (~5 s).
  - Gently tap accelerator or turn A/C on to see ICE start / HV current direction.
  ```powershell
  python tools/probe_car.py --port COM5 --log --from-probe reference/captures/probe-*.json --tag stationary-cal
  ```

---

## Part 2: Fully Automatic Hands-Free Driving Capture

Once Part 1 is complete, start the driving capture **while still parked** and leave the laptop untouched on the passenger seat:

```powershell
python tools/probe_car.py --port COM5 --log --from-probe reference/captures/probe-*.json --tag drive-cal
```

What this does automatically:
- **Probe-driven command list:** Polls only commands that actually answered (`outcome == "data"`) in your parked probes, including answering alternates (`7E2`/`7E0`, `7D2 221069` for regen unit calibration) and any answering DC-DC PIDs, while skipping parked-only `747` battery block dumps (`ondemand`).
- **Preserves flow-control settings:** Any PID that required `explicit_rescue` (`ATFCSH`/`ATFCSD300000`/`ATFCSM1`) during the probe automatically uses explicit flow control while logging.
- **Tiered polling:** `fast` PIDs run every cycle; `medium` PIDs (`015B`, `0149`, `0110`, `0142`, `106E`, DC-DC) every 5 cycles; `slow` PIDs (temperatures, `0163`, fuel level) every 20 cycles.
- **Sleep prevention & auto-reconnect:** Keeps Windows awake (`SetThreadExecutionState`) and automatically reconnects over Bluetooth SPP if a link dropout occurs, without dropping valid PIDs.
- **Crash-safe output:** Flushes every cycle to `reference/captures/log-<timestamp>.csv` and writes a companion `.meta.json`.

### Suggested driving maneuvers (5–15 min loop)
For clean calibration of every open item in `docs/PLAN.md`, include:
1. **Warm-up:** Start from as cold as practical so `ECT` crosses 40 °C and 70 °C and you observe the first EV stop.
2. **Braking variety:** Several gentle regen-only slows (`BRAKE_PRESSURE_V` resting vs `REGEN_TORQUE_NM`) plus a few firmer stops into friction braking (`STOP_LIGHT` + higher `BRAKE_PRESSURE_V`).
3. **Acceleration & steady cruise:** A brisk acceleration (to verify `HV_CURRENT` sign and high `ICE_KW`) and a few minutes of steady cruising (for real-world `BSFC` bands).

When you are **safely parked** again, press `Ctrl+C` in the terminal to finish cleanly.

---

## Part 3: Post-Capture Analysis & Commit

1. Run the offline analyzer across all probe JSONs and driving CSVs:
   ```powershell
   python tools/analyze_captures.py
   ```
2. Review the calibration summary (`HV_CURRENT` sign, `BRAKE_PRESSURE_V` resting vs pressed, `7D2 221069` unit vs `7B0 2148`, `BSFC` percentiles, warm-up `ECT`, DC-DC comparison, `747 22182E` byte layout).
3. Commit and push captures back to GitHub (check `git status` first; `reference/captures/` is tracked):
   ```powershell
   git add reference/captures/
   git commit -m "Add MY2022 Corolla Hybrid 2.0L probe and calibration captures"
   git push origin main
   ```
4. Update `tools/build_profile.py`, `core/src/test/.../ObdDecodingTest.kt`, and `docs/PLAN.md` from the verified captures.

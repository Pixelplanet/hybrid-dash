# HybridDash Signal & Telemetry Reference (MY2022 Corolla Hybrid 2.0L)

Verified against real captures on VIN `SB1Z53BE00E******` (2022 Toyota Corolla Hybrid 2.0L, E210, M20A-FXS, NiMH HV pack) via OBDLink LX (`STN1155 V5.6.15`) in `reference/captures/`.

- **Bus rule:** Read-only services `01`, `09`, `21`, `22` only (`ObdSafety`).
- **Sustained poll rate:** `13.4–14.3 req/s` (`0` reconnects across 1,316 drive cycles).
- **Mode 01 quirk:** Physical `7E0`/`7E2` return `NO DATA`; functional broadcast `7DF` (with `ATCRA` cleared) answers all 13 baseline Mode 01 PIDs across ECUs `7E8`, `7EA`, `7EE`.

---

## 1. Active Polled Signals (`tools/build_profile.py`)

### Fast Tier (polled every cycle)
| ECU (`hdr -> rax`) | Request | Role(s) | Unit / Range Observed | Meaning & Notes |
| --- | --- | --- | --- | --- |
| `7DF -> 7E8` | `01 0C` | `ICE_RPM` | `rpm` (`0..6000`) | Engine crankshaft speed; `< 50` indicates EV/ICE-off |
| `7DF -> 7E8` | `01 0D` | `SPEED_KMH` | `km/h` (`0..140`) | Vehicle speedometer reading (typically ~3–4% above GPS) |
| `7DF -> 7E8` | `01 62` | `ICE_TORQUE_PCT` | `%` (`-125..125`) | Actual engine torque percent of reference torque |
| `7DF -> 7E8` | `01 9D` | `FUEL_RATE_GS` | `g/s` (`0..8+`) | Direct fuel mass flow rate; primary source for `L/100km`, `L/h`, BSFC, and ICE η |
| `7DF -> 7EA` | `01 9A` | `HV_VOLTAGE`, `HV_CURRENT` | `V` (`240..280`), `A` (`-101..+115`) | HV pack terminal V & A; `+` = discharge, `-` = charge/regen |
| `7D2 -> 7DA` | `22 10A1` | `MG2_RPM`, `MG2_TORQUE_NM` | `rpm` (`0..13024`), `Nm` (`-63..+159`) | Electric traction motor speed & torque |
| `7B0 -> 7B8` | `21 48` | `REGEN_TORQUE_NM` | `Nm` (`0..35`) | Brake ECU regenerative torque operation |
| `7B0 -> 7B8` | `21 1F` | `STOP_LIGHT` | `0/1` | Brake pedal stop-light switch |
| `7B0 -> 7B8` | `21 A3` | `BRAKE_SLA_MA`, `BRAKE_SLR_MA` | `mA` | Hydraulic brake solenoid currents (`SLA > 15 mA` or `SLR > 80 mA` = friction blending) |
| `7B0 -> 7B8` | `21 58` | `REGEN_COOPERATION` | `0/1` | Brake ECU active cooperative regen flag |

### Medium Tier
| ECU (`hdr -> rax`) | Request | Role(s) | Unit / Range Observed | Meaning & Notes |
| --- | --- | --- | --- | --- |
| `7DF -> 7EA` | `01 5B` | `HV_SOC` | `%` (`~40..80`) | HV NiMH state of charge |
| `7DF -> 7EA` | `01 49` | `ACCEL_PEDAL` | `%` (`~15.7` resting) | Accelerator pedal position D (helps separate coasting vs. drive) |
| `7DF -> 7E8` | `01 10` | `MAF_GS` | `g/s` | Mass air flow fallback if `01 9D` is unavailable |
| `7DF -> 7E8` | `01 42` | `AUX_V` | `V` (`14.2–14.4` READY, `10.4` IG-ON) | 12 V bus voltage seen by ECM |
| `7D2 -> 7DA` | `22 106E` | `AC_KW` | `kW` (`0..2+`) | High-voltage A/C compressor power draw |
| `7D2 -> 7DA` | `22 1061` | `SHIFT_GEAR` | `P/R/N/D/B` | Current gear selector position (`0=P`, `2=R`, `4=N`, `6=D`, `8=B`) |
| `7D2 -> 7DA` | `22 15F7` | `AUX_CURRENT_A` | `A` (`+1.8` READY, `-56.3` IG-ON) | 12 V battery post sensor (`+` charging, `-` discharging) |
| `7D2 -> 7DA` | `22 1076` | `READY_STATE` | `0/1` | `1` = READY (DC-DC active), `0` = IG-ON / ACC (DC-DC off) |
| `7B0 -> 7B8` | `21 47` | `LATERAL_G`, `LONGITUDINAL_G` | `g` (`-2.5..+2.5`) | 2-axis accelerometer; gates fuel float anti-slosh filter when car is level (`\|g\| <= 0.04`) |

### Slow Tier
| ECU (`hdr -> rax`) | Request | Role(s) | Unit / Range Observed | Meaning & Notes |
| --- | --- | --- | --- | --- |
| `7DF -> 7E8` | `01 05` | `COOLANT_C` | `°C` (`50..88`) | Engine coolant temperature; drives warm-up stage detection |
| `7DF -> 7E8` | `01 3C` | `CATALYST_C` | `°C` (`282..709`) | Catalyst bank 1 sensor 1 |
| `7DF -> 7E8` | `01 46` | `AMBIENT_C` | `°C` (`-3..+13`) | Outside air temperature |
| `7DF -> 7E8` | `01 63` | `ICE_TORQUE_REF_NM` | `Nm` (`238` on M20A-FXS) | Engine reference torque for `01 62` scaling |
| `7D2 -> 7DA` | `22 1814` | `HV_TEMP_1_C..3_C` | `°C` (`1.9..19.0`) | 3 NiMH HV battery pack thermistors |
| `7D2 -> 7DA` | `22 180B` | `HV_INTAKE_C` | `°C` (`7.8`) | HV battery pack intake air temperature thermistor |
| `7D2 -> 7DA` | `22 1802` | `HV_FAN_PCT` | `%` (`0..100`) | HV battery cooling blower speed |
| `7D2 -> 7DA` | `22 1807` | `HV_WIN_KW`, `HV_WOUT_KW` | `kW` (`-26.6`, `+14.7` @ `8 °C`) | HV pack charge (`Win`) and discharge (`Wout`) power limits |
| `7D2 -> 7DA` | `22 1809` | `HV_BLK_V_1..10` | `V` (`17.27–17.37` / `34.50–34.70`) | All 10 NiMH block voltages (5×12-cell + 5×24-cell = 180 cells total) |
| `7D2 -> 7DA` | `22 180A` | `HV_BLK_MIN_IDX`, `MAX_IDX`, `MIN_V`, `MAX_V` | idx `1..10`, normalized 12c `V` | Lowest/highest block indices and normalized min/max voltages (`ΔV`) |
| `7D2 -> 7DA` | `22 1813` | `HV_BLK_R_1..10` | `mΩ` (`22..23`) | Internal resistance for each of the 10 HV battery blocks |
| `7D2 -> 7DA` | `22 10A4` | `INV_GEN_C` | `°C` | Generator (MG1) inverter temperature |
| `7D2 -> 7DA` | `22 10A5` | `INV_MOTOR_C` | `°C` | Traction motor (MG2) inverter temperature |
| `7D2 -> 7DA` | `22 10A7` | `BOOST_CONV_C` | `°C` | HV boost converter upper temperature |
| `7D2 -> 7DA` | `22 10B2` | `INV_COOLANT_C` | `°C` | Inverter cooling loop temperature |
| `7D2 -> 7DA` | `22 1040` | `TRANSAXLE_OIL_C` | `°C` | eCVT transaxle fluid temperature |
| `700 -> 708` | `22 1F5C` | `OIL_C` | `°C` (`19..90+`) | Engine oil temperature (lags coolant during warm-up) |
| `7C0 -> 7C8` | `22 1022` | `FUEL_LEVEL_L` | `L` (`~45` full) | Instrument cluster fuel tank remaining liters |
| `7D2 -> 7DA` | `22 10B0` | `HV_BOOST_VL_V`, `HV_BOOST_VH_V` | `V` (`256.5 -> 400.5+`) | HV voltage before & after inverter boost converter |
| `700 -> 708` | `22 1074` | `OIL_PRESSURE_KPA` | `kPa` (`~103+`) | Engine oil pressure |
| `7C4 -> 7CC` | `21 21` | `CABIN_C` | `°C` | Cabin interior temperature sensor |
| `7D2 -> 7DA` | `22 15F8` | `AUX_TEMP_C` | `°C` (`-2.1..0`) | 12 V battery temperature |
| `7D2 -> 7DA` | `22 106C` | `HV_SOC_MIN`, `HV_SOC_MAX` | `%` (`58..68`) | HV battery operating SOC window min / max |
| `7D2 -> 7DA` | `22 1FA6` | `ODOMETER_KM` | `km` | Vehicle odometer reading |
| `7D2 -> 7DA` | `22 15E5` | `AUX_CAPACITY_AH` | `Ah` (`45.0`) | 12 V battery nominal capacity |
| `7D2 -> 7DA` | `22 15E8` | `AUX_AH_IN`, `AUX_AH_OUT`, `READY_HOURS` | `Ah`, `h` | 12 V lifetime Ah in/out and total READY operating hours |
| `750:2A -> 758` | `21 30` | `TPMS_PRESSURE_1..4_BAR` | `bar` (`2.03..2.29`) | 4-wheel TPMS pressures (`raw / 58 - 0.5 bar`; extended addr `ATCEA2A` + `ATTA2A`) |
| `750:2A -> 758` | `21 16` | `TPMS_TEMP_1..4_C` | `°C` (`14..17`) | 4-wheel TPMS temperatures (`raw - 40 °C`; extended addr `750:2A`) |
| `750:2A -> 758` | `21 32` | `TPMS_THRESHOLD_1..4_BAR` | `bar` (`1.91`) | 4-wheel low-pressure warning thresholds (`raw / 58 - 0.5 bar`) |

### Verified Alternates (disabled in live polling to avoid duplicate bus traffic)
- `7D2 22 1F9A` (alt HV V/A), `7D2 22 1F5B` (alt HV SOC), `7D2 22 1069` (confirmed torque-scale regen `0..-175`, ~3× `MG2_TQ`, not kW).

---

## 2. Derived Metrics & How Signals Combine

| Derived Metric | Formula / Inputs | Meaning for the Driver |
| --- | --- | --- |
| **ICE Power (`kW`)** | `ICE_RPM × (ICE_TORQUE_PCT / 100 × ICE_TORQUE_REF_NM) / 9549` | Mechanical engine output (peaked at `128.61 kW` @ `6000 rpm`). |
| **HV Power (`kW`)** | `HV_VOLTAGE × HV_CURRENT / 1000` | Electrical pack power (`+` = assisting/EV, `-` = charging/regen). |
| **Quantitative Power Flow** | `ICE_kW`, `HV_kW`, `SPEED_KMH`, `BRAKE`, `ACCEL_PEDAL` | Splits energy into `ICE→Wheels`, `ICE→HV`, `HV→Wheels`, `Wheels→HV` (regen), and `Total Wheel kW`, with mode (`EV`, `HYBRID`, `CHARGE`, `REGEN`, `ICE`, `IDLE`). |
| **Fuel Consumption** | `FUEL_RATE_GS` (`g/s` → `L/h` at `745 g/L`) + `SPEED_KMH` | `L/100km` while moving (`>= 3 km/h`), `L/h` while stopped (`< 3 km/h`). |
| **Est. Fuel Range (`km`)** | `FUEL_LEVEL_L / tripAvgL100 × 100` | Realistic distance remaining from exact tank liters (avoids Toyota's ~7 L early reserve warning). |
| **EV Share (`%` dist & `%` time)** | `ICE_RPM < 50` integrated over `tripKm` & `tripTime` | Fraction of trip distance and time driven with the engine off. |
| **BSFC (`g/kWh`) & ICE / Hybrid η (`%`)** | `FUEL_RATE_GS`, `ICE_kW`, `HV_kW` (`43.0 kJ/g` EN228 LHV) | Atkinson engine efficiency (`225/235/245 g/kWh` bands ≈ `35–38%` η); Hybrid trip η credits net stored energy recovery. |
| **Regen vs. Engine Charge (`Wh`)** | `HV_kW` integrated by brake/coast vs. throttle/idle | Separates free regenerative braking energy from fuel-generated charging. |
| **12 V Battery Power (`W`)** | `AUX_V × AUX_CURRENT_A` | Exact net power going into (`+`) or out of (`-`) the 12 V battery (`+25 W` READY vs `-583 W` IG-ON). |
| **Parked EV DC-DC Est (`W`)** | `(HV_kW - AC_kW) × 1000` when parked, `ICE off`, `READY` | Estimates DC-DC converter + inverter standby draw while stationary (MY2025 `22 111C..111F` converter current PIDs are unsupported on MY2022). |
| **Brake Coach** | `BRAKE_SLA_MA`, `BRAKE_SLR_MA`, `REGEN_COOPERATION`, `STOP_LIGHT` | `SLA > 15 mA` or `SLR > 80 mA` flags hydraulic friction braking vs. pure regen (`SLA = 0, SLR ~ 35 mA`). |
| **Warm-up Stage (`S1a..S4`)** | `COOLANT_C`, `ICE_RPM`, time | Explains why the engine stays on (`40 °C` / `70 °C` thresholds; `< 40 °C` cold start still needs calibration). |
| **OBD vs. GPS Speed `Δ`** | `SPEED_KMH - gpsSpeedKmh` | Shows dashboard speedometer over-read (typically `+3–4%`). |

---

## 3. Other Verified Signals Available on the Car (Captured, Not Polled Live Yet)

From `reference/captures/probe-all-20261126-184241.json` (120 answering commands total) — kept out of live driving polls to preserve the `14 req/s` loop, and available for future diagnostics screens or Capture tests:

- **Chassis & Dynamics (`7B0`):** 4× individual wheel speeds (`21 03` / `7D2 22 1075`), lateral & longitudinal G-force / yaw rate / steering angle (`21 47`), deceleration (`21 05`), wheel acceleration (`21 42`), ABS/VSC/TRAC intervention flags (`21 5A`, `21 5F`), brake warning flags (`21 3D`).
- **Engine Internals (`700`):** electric water pump RPM (`22 1043` / `2827`), radiator fan duty (`22 1046`), high/low fuel rail pressure (`22 1F6D`, `22 10CD`), knock feedback & learned knock (`22 105C`), per-cylinder misfires (`22 10A5`, `22 10A7`), VVT-iE intake/exhaust angles (`22 106F`, `1071`, `1087`, `1088`), injector pulse (`22 1018`), DPF/GPF diff pressure (`22 1F7A`), `CATEMP12` (`22 1F3E`), ECU internal temp (`22 105E`).
- **Climate (`7C4`):** A/C compressor actual/target RPM (`21 49`, `21 4A`), blower speed level (`21 3C`), evaporator fin thermistor (`21 4B`), air mix/outlet/inlet servo positions (`21 41`, `21 43`, `21 44`).
- **Hybrid / Battery / Vehicle (`7D2`):** secondary odometer (`22 0103`), voltage before SMR (`22 107E`), key cycle counter (`22 0102`), dual accel pedal sensors (`22 1F49`, `22 1F4A`), `22 181D` HV pack current (matches `01 9A`), plus already-promoted HV block/limit (`1807`, `1809`, `180A`, `180B`, `1813`), gear (`1061`), odometer (`1FA6`), SOC window (`106C`), and 12 V health (`15E5`, `15E8`) PIDs in Section 1.
- **TPMS (`750:2A -> 758`, verified live 2026-12-04 in `reference/captures/capture-missing_pids-20261204-103634.json` & `capture-tpms_discovery-20261204-103759.json`):**
  - Requires extended addressing `ATCEA2A` + `ATTA2A` (`ElmClient` handles this automatically per command via `ObdCommand.eax = "2A"`, then restores `ATCEA` / `ATTAF1` for standard ECUs).
  - Registered wheel sensor IDs: `21 0F` (`09E0E748` — Slot 2 / 4th sensor!), `21 10` (`09E09062`), `21 11` (`09E0E73E`), `21 12` (`09E0E6CF`), plus empty spare slot `21 13` (`00000000`).
  - Live data frames (now active in Slow Tier): `21 30` pressures (`A2 A1 A1 93` → `2.29 / 2.28 / 2.28 / 2.03 bar`), `21 16` temperatures (`39 38 36 36` → `17 / 16 / 14 / 14 °C`), and `21 32` low-pressure thresholds (`8C 8C 8C 8C` → `1.91 bar`). Toyota `750:2A` transmits wheels in clockwise order `FL (S1), FR (S2), RR (S3), RL (S4)` (confirmed 2026-12-18 via live tire inflation test; `TelemetryAssembler` maps `S4 -> RL` and `S3 -> RR`).
  - Additional decoded/observational TPMS Mode 21 registers: `21 1B` (`4080`), `21 1C` (`25`), `21 1F` (`013032313230` = ASCII `02120` ID prefix/config), `21 20` (`8001E001`), `21 31` (`0981`), `21 33` (`06` — bar/temp unit or sensor count config).

---

## 4. Known Unsupported PIDs & Open Investigations

- **Confirmed unsupported on MY2022:**
  - Physical Mode 01 (`7E0`/`7E2`) → `NO DATA` (use `7DF`)
  - MY2025 DC-DC converter PIDs (`7D2 22 111C..111F`) → NRC `0x31`
  - `747` HV battery ECU (`22 182E`, `22 1814`, `22 1819`) → `NO DATA`, and `7E3` → `NO DATA` (HV battery data lives on `7D2`)
  - `7D2 22 1819` / `22 182E` / `22 1829` / `22 182A` → NRC `0x31`; `7D2 21 81/82/95` → NRC `0x11` (pack blocks & resistances use **`7D2 22 1809` / `180A` / `1813`**)
  - `750:2A` Mode `22` (`1004`, `1005`, `2021`) → NRC `0x11` (TPMS ECU is Mode `21` only; `21 14`/`21 15` → NRC `0x12`)
  - `7C0 22 1020` / `1023..102A` → NRC `0x31`, `7DF 01 2F` → `NO DATA` (`7C0 22 1022` + `FuelLevelFilter` is the sole fuel tank PID)
  - `7B0 21 07` wheel cylinder pressure → NRC `0x12` (replaced by `7B0 21 A3`)
  - `7E0 21 49` / `700 22 F19D` → unsupported
- **HV block `ΔV` under load (observed 2026-12-04 18.54 km drive):**
  - Bundled drive (`S2 -> S3 -> S4` warm-up, `64–89 °C`), odometer `26946.7 -> 26965.9 km`, `436 Wh` regen braking, `35.8%` ICE η / `43.5%` Hybrid η, and brief `ΔV` spikes up to `0.59–0.78 V` under transient load (`46%` SOC, `23 mΩ` max R).
- **Cold start & HV cooling fan:**
  - Cold start (`15 °C` coolant, `11 °C` oil, `8.5 °C` HV pack) verified on 2026-12-18: `WarmupStageDetector` walked `S1A -> S1B -> S2 -> S3 -> S4`, and `Wout` ramped `+14.9 -> +22.5 kW` across `8.6 -> 27.5 °C` pack temp. `22 1802` HV cooling fan remained `0%` up to `27.5 °C` (summer heat `> 30 °C` still pending).

#!/usr/bin/env python3
"""Builds core/src/main/resources/profiles/corolla_2022_20l.json from the OBDb
signalsets in reference/obdb/ so formulas are copied, never retyped (except
explicitly documented MY2022 fixes).

Confidence levels:
  verified_2022  - response captured on a MY2022 Corolla Hybrid (OBDb or owner captures)
  sibling_tested - captured on a MY2020 Corolla Hybrid or a Lexus UX / C-HR (same M20A-FXS powertrain)
  unverified     - present in a signalset but never confirmed; must pass the car probe

Run: python tools/build_profile.py
"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REF = ROOT / "reference" / "obdb"
OUT = ROOT / "core" / "src" / "main" / "resources" / "profiles" / "corolla_2022_20l.json"

SAE, COROLLA, UX = "SAEJ1979", "Toyota-Corolla-Hybrid", "Lexus-UX"

# Explicit MY2022 formula fixes where OBDb's sibling definition is wrong for this car.
FMT_OVERRIDES = {
    (COROLLA, "7D2", "22", "1814", "COROLLAHYBRID_HYBRID_BAT_T_1"): {
        "bix": 0, "len": 16, "mul": 19531, "div": 5000000, "add": -50, "unit": "celsius",
    },
    (COROLLA, "7D2", "22", "1814", "COROLLAHYBRID_HYBRID_BAT_T_2"): {
        "bix": 16, "len": 16, "mul": 19531, "div": 5000000, "add": -50, "unit": "celsius",
    },
    (COROLLA, "7D2", "22", "1814", "COROLLAHYBRID_HYBRID_BAT_T_3"): {
        "bix": 32, "len": 16, "mul": 19531, "div": 5000000, "add": -50, "unit": "celsius",
    },
}

# (source, source hdr, service, pid, hdr override, rax override, tier, confidence, enabled, {signal id: role}, note)
SPEC = [
    # --- Baseline: standard SAE J1979 PIDs (must use functional 7DF on MY2022; 7E0/7E2 return NO DATA) ---
    (SAE, "7E0", "01", "0C", "7DF", "7E8", "fast", "verified_2022", True, {"RPM": "ICE_RPM"},
     "MY2022 answers Mode 01 on functional 7DF; physical 7E0 returns NO DATA."),
    (SAE, "7E0", "01", "0D", "7DF", "7E8", "fast", "verified_2022", True, {"VSS": "SPEED_KMH"}, None),
    (SAE, "7E0", "01", "62", "7DF", "7E8", "fast", "verified_2022", True, {"TQ_ACT": "ICE_TORQUE_PCT"}, None),
    (SAE, "7E0", "01", "9D", "7DF", "7E8", "fast", "verified_2022", True, {"FUEL_RATE_ALT": "FUEL_RATE_GS"}, None),
    (SAE, "7E0", "01", "9A", "7DF", "7EA", "fast", "verified_2022", True,
     {"HEV_BATT_V": "HV_VOLTAGE", "HEV_BATT_A": "HV_CURRENT"},
     "Hybrid ECU 7EA answers Mode 01 on functional 7DF. Current sign (+ = discharge, - = regen) verified on MY2022."),
    (SAE, "7E0", "01", "5B", "7DF", "7EA", "medium", "verified_2022", True, {"BAT_SOC": "HV_SOC"}, None),
    (SAE, "7E0", "01", "49", "7DF", "7EA", "medium", "verified_2022", True, {"APP_D": "ACCEL_PEDAL"}, None),
    (SAE, "7E0", "01", "10", "7DF", "7E8", "background", "verified_2022", True, {"MAF": "MAF_GS"}, None),
    (SAE, "7E0", "01", "42", "7DF", "7E8", "medium", "verified_2022", True, {"VPWR": "AUX_V"}, None),
    (SAE, "7E0", "01", "05", "7DF", "7E8", "slow", "verified_2022", True, {"ECT": "COOLANT_C"}, None),
    (SAE, "7E0", "01", "3C", "7DF", "7E8", "slow", "verified_2022", True, {"CATEMP11": "CATALYST_C"}, None),
    (SAE, "7E0", "01", "46", "7DF", "7E8", "slow", "verified_2022", True, {"AAT": "AMBIENT_C"}, None),
    (SAE, "7E0", "01", "63", "7DF", "7E8", "background", "verified_2022", True, {"TQ_REF": "ICE_TORQUE_REF_NM"}, None),

    # --- Enhanced: Toyota UDS / Mode 21, all verified on owner's MY2022 car ---
    (COROLLA, "7D2", "22", "10A1", None, None, "medium", "verified_2022", True,
     {"COROLLAHYBRID_RPM_7D2": "MG2_RPM", "COROLLAHYBRID_TQ": "MG2_TORQUE_NM"}, None),
    (COROLLA, "7B0", "21", "48", None, None, "fast", "verified_2022", True,
     {"COROLLAHYBRID_FR_REGEN_OPERATION": "REGEN_TORQUE_NM"}, None),
    (COROLLA, "7B0", "21", "1F", None, None, "fast", "verified_2022", True,
     {"COROLLAHYBRID_STOP_LIGHT_SW": "STOP_LIGHT"}, None),
    (COROLLA, "7B0", "21", "A3", None, None, "fast", "verified_2022", True,
     {"COROLLAHYBRID_SLA_SOLENOID_CURRENT": "BRAKE_SLA_MA", "COROLLAHYBRID_SLR_SOLENOID_CURRENT": "BRAKE_SLR_MA"},
     "Hydraulic brake solenoid currents replacing unsupported 7B0 2107; SLA>15mA or SLR>80mA marks friction braking."),
    (COROLLA, "7B0", "21", "58", None, None, "medium", "verified_2022", True,
     {"COROLLAHYBRID_REGEN_COOPERATION": "REGEN_COOPERATION"}, None),
    (COROLLA, "7D2", "22", "106E", None, None, "medium", "verified_2022", True,
     {"COROLLAHYBRID_AC_POWER_CONS": "AC_KW"}, None),
    (COROLLA, "7D2", "22", "15F7", None, None, "medium", "verified_2022", True,
     {"COROLLAHYBRID_12V_C": "AUX_CURRENT_A"},
     "12V battery charge/discharge current (+1.8A in READY, -56A under load in IG-ON)."),
    (UX, "7D2", "22", "1076", None, None, "medium", "verified_2022", True,
     {"UX_READY": "READY_STATE"}, "1 in READY, 0 in IG-ON."),
    (COROLLA, "7B0", "21", "47", None, None, "medium", "verified_2022", True,
     {
         "COROLLAHYBRID_LAT_G": "LATERAL_G",
         "COROLLAHYBRID_LNG_G": "LONGITUDINAL_G",
         "COROLLAHYBRID_YAW_RATE": "YAW_RATE_DPS",
         "COROLLAHYBRID_STEER_ANGLE": "STEER_ANGLE_DEG",
     },
     "2-axis G-sensor, yaw rate, and steering angle (all verified MY2022 Dec 4 capture)."),
    (COROLLA, "7D2", "22", "1814", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_HYBRID_BAT_T_1": "HV_TEMP_1_C",
      "COROLLAHYBRID_HYBRID_BAT_T_2": "HV_TEMP_2_C",
      "COROLLAHYBRID_HYBRID_BAT_T_3": "HV_TEMP_3_C"},
     "3 HV battery pack thermistors on 7D2; scaled to Celsius (OBDb lists Fahrenheit and 8-bit sensor 2)."),
    (COROLLA, "7D2", "22", "1802", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_HYBRID_BAT_1_FAN": "HV_FAN_PCT"}, None),
    (COROLLA, "7D2", "22", "10A4", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_GEN_INVERTER_T": "INV_GEN_C"}, None),
    (COROLLA, "7D2", "22", "10A5", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_MOTOR_INVERTER_T": "INV_MOTOR_C"}, None),
    (COROLLA, "7D2", "22", "10A7", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_BOOSTING_CONV_T_HI": "BOOST_CONV_C"}, None),
    (COROLLA, "7D2", "22", "10B2", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_INVRT_COOLANT_T": "INV_COOLANT_C"}, None),
    (COROLLA, "7D2", "22", "1040", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_TRANSAXLE_OIL_T": "TRANSAXLE_OIL_C"}, None),
    (UX, "700", "22", "1F5C", None, None, "slow", "verified_2022", True,
     {"UX_EOT_V2": "OIL_C"}, None),
    (COROLLA, "7C0", "22", "1022", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_FLV": "FUEL_LEVEL_L"}, None),
    (COROLLA, "7D2", "22", "10B0", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_VL_V_BEFORE_BOOSTING": "HV_BOOST_VL_V",
      "COROLLAHYBRID_VH_V_AFTER_BOOSTING": "HV_BOOST_VH_V"},
     "HV pack vs boosted inverter DC bus voltage."),
    (UX, "700", "22", "1074", None, None, "slow", "verified_2022", True,
     {"UX_EOP": "OIL_PRESSURE_KPA"}, "Engine oil pressure."),
    (COROLLA, "7C4", "21", "21", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_CABIN_T": "CABIN_C"}, "Cabin interior temperature."),
    (COROLLA, "7D2", "22", "15F8", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_12V_T": "AUX_TEMP_C"}, "12V battery temperature."),
    (UX, "7D2", "22", "1061", None, None, "medium", "verified_2022", True,
     {"UX_SHIFT": "SHIFT_GEAR"}, "Shift selector position (0=P, 2=R, 4=N, 6=D, 8=B)."),
    (COROLLA, "7D2", "22", "106C", None, None, "background", "verified_2022", True,
     {"COROLLAHYBRID_HVBAT_SOC_MAX": "HV_SOC_MAX", "COROLLAHYBRID_HVBAT_SOC_MIN": "HV_SOC_MIN"},
     "HV battery operating SOC window."),
    (UX, "7D2", "22", "1FA6", None, None, "background", "verified_2022", True,
     {"UX_ODO_1FA6": "ODOMETER_KM"}, "Vehicle odometer in km."),
    (UX, "7D2", "22", "15E5", None, None, "background", "verified_2022", True,
     {"UX_12V_CAP": "AUX_CAPACITY_AH"}, "12V battery nominal capacity in Ah."),
    (UX, "7D2", "22", "15E8", None, None, "background", "verified_2022", True,
     {"UX_12V_AH_IN": "AUX_AH_IN", "UX_12V_AH_OUT": "AUX_AH_OUT", "UX_READY_HOURS": "READY_HOURS"},
     "12V battery lifetime Ah in/out and READY hours."),
    (COROLLA, "750", "21", "30", None, None, "background", "verified_2022", True,
     {
         "COROLLAHYBRID_TP_FL": "TPMS_PRESSURE_1_BAR",
         "COROLLAHYBRID_TP_FR": "TPMS_PRESSURE_2_BAR",
         "COROLLAHYBRID_TP_RL": "TPMS_PRESSURE_3_BAR",
         "COROLLAHYBRID_TP_RR": "TPMS_PRESSURE_4_BAR",
     },
     "TPMS 4 tire pressures (bar) via extended addressing 750:2A (verified MY2022 Dec 4 capture)."),
    (COROLLA, "750", "21", "16", None, None, "background", "verified_2022", True,
     {
         "COROLLAHYBRID_TT_FL": "TPMS_TEMP_1_C",
         "COROLLAHYBRID_TT_FR": "TPMS_TEMP_2_C",
         "COROLLAHYBRID_TT_RL": "TPMS_TEMP_3_C",
         "COROLLAHYBRID_TT_RR": "TPMS_TEMP_4_C",
     },
     "TPMS 4 tire temperatures (C) via extended addressing 750:2A (verified MY2022 Dec 4 capture)."),
    (UX, "700", "22", "105C", None, None, "slow", "verified_2022", True,
     {
         "UX_KNOCK_CORRECT_LEARNED_VALUE": "KNOCK_LEARNED_DEG",
         "UX_KNOCK_FEEDBACK_VALUE": "KNOCK_FEEDBACK_DEG",
     },
     "Engine knock correction learned advance and feedback (verified MY2022 Dec 4 capture)."),
    (UX, "700", "22", "10A5", None, None, "slow", "verified_2022", True,
     {"UX_MIS_ALL": "MISFIRE_TOTAL"},
     "Total engine misfire count across all cylinders (verified MY2022 Dec 4 capture)."),
    (UX, "700", "22", "10A7", None, None, "slow", "verified_2022", True,
     {
         "UX_MIS_1": "MISFIRE_CYL_1",
         "UX_MIS_2": "MISFIRE_CYL_2",
         "UX_MIS_3": "MISFIRE_CYL_3",
         "UX_MIS_4": "MISFIRE_CYL_4",
     },
     "Per-cylinder misfire counts C1-C4 (verified MY2022 Dec 4 capture)."),
    # --- Newly verified from capture-diagnostic_extras-20261204-163140.json ---
    (COROLLA, "7B0", "21", "03", None, None, "medium", "verified_2022", True,
     {
         "COROLLAHYBRID_TIRE_FL_SPD": "WHEEL_SPEED_FL_KMH",
         "COROLLAHYBRID_TIRE_FR_SPD": "WHEEL_SPEED_FR_KMH",
         "COROLLAHYBRID_TIRE_RL_SPD": "WHEEL_SPEED_RL_KMH",
         "COROLLAHYBRID_TIRE_RR_SPD": "WHEEL_SPEED_RR_KMH",
     },
     "4 individual wheel speeds (verified MY2022 Dec 4 capture)."),
    (UX, "700", "22", "1043", None, None, "slow", "verified_2022", True,
     {
         "UX_EWP_TARGET_VSS": "EWP_TARGET_RPM",
         "UX_EWP_RPM": "EWP_ACTUAL_RPM",
     },
     "Electric water pump target and actual RPM."),
    (UX, "700", "22", "1046", None, None, "slow", "verified_2022", True,
     {"UX_COOLING_FAN_DUTY_RATIO": "RAD_FAN_DUTY_PCT"},
     "Radiator cooling fan duty ratio."),
    (UX, "700", "22", "1F6D", None, None, "slow", "verified_2022", True,
     {
         "UX_HFP_TARGET": "HFP_TARGET_KPA",
         "UX_HFP_ACTUAL": "HFP_ACTUAL_KPA",
         "UX_LOW_FUEL_PRESSURE": "LFP_KPA",
     },
     "D-4S high-pressure fuel rail target/actual and low-pressure port fuel rail."),
    (UX, "700", "22", "1087", None, None, "slow", "verified_2022", True,
     {"UX_INTAKE_VVT_CHANGE_ANGLE_BANK_1": "VVT_INTAKE_DEG"},
     "Intake VVT-iE actual advance angle."),
    (UX, "700", "22", "1088", None, None, "slow", "verified_2022", True,
     {"UX_EXHAUST_VVT_ANGLE_B1": "VVT_EXHAUST_DEG"},
     "Exhaust VVT actual angle."),
    (UX, "700", "22", "1F7A", None, None, "slow", "verified_2022", True,
     {"UX_DPF_DIFF_P": "GPF_DIFF_P_KPA"},
     "GPF particulate filter differential pressure."),
    (UX, "700", "22", "1F3E", None, None, "slow", "verified_2022", True,
     {"UX_CAT_T_12": "CATALYST_B1S2_C"},
     "Post-catalyst Bank 1 Sensor 2 temperature."),
    (UX, "700", "22", "106C", None, None, "background", "verified_2022", True,
     {"UX_DIST_SINCE_BAT_DISC": "DIST_SINCE_12V_RESET_KM"},
     "Distance driven since 12V battery disconnect."),
    (COROLLA, "7C4", "21", "3C", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_BLOWER_MOTOR_SPEED_LEVEL": "HVAC_BLOWER_LEVEL"},
     "HVAC cabin blower speed level."),
    (COROLLA, "7C4", "21", "49", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_COMP_SPD": "HVAC_COMP_RPM"},
     "A/C electric compressor speed."),
    (COROLLA, "7C4", "21", "4B", None, None, "slow", "verified_2022", True,
     {"COROLLAHYBRID_EVAP_FIN_THERMISTOR": "HVAC_EVAP_C"},
     "A/C evaporator fin temperature."),

    # --- Alternates verified on MY2022: kept disabled to avoid duplicate polling ---
    (COROLLA, "7D2", "22", "1F9A", None, None, "fast", "verified_2022", False,
     {"COROLLAHYBRID_HVBAT_V": "HV_VOLTAGE", "COROLLAHYBRID_HVBAT_C": "HV_CURRENT"}, "Alternate for 7DF 01 9A."),
    (COROLLA, "7D2", "22", "1F5B", None, None, "medium", "verified_2022", False,
     {"COROLLAHYBRID_SOC": "HV_SOC"}, "Alternate for 7DF 01 5B."),
    (COROLLA, "7D2", "22", "1069", None, None, "fast", "verified_2022", False,
     {"COROLLAHYBRID_MOTOR_REGENERATIVE_BREAK": "REGEN_TORQUE_NM"},
     "Confirmed torque/Nm-scale (0 to -175.38, ~3x MG2_TQ), not kW. Alternate for 7B0 21 48."),
]

# Verified directly on owner's MY2022 Corolla Hybrid (SB1Z53BE00E096108, capture 2026-12-02)
# where OBDb either lacked the DID or targeted absent ECU 747.
CUSTOM_COMMANDS = [
    {
        "hdr": "7D2",
        "rax": "7DA",
        "cmd": {"22": "1807"},
        "tier": "medium",
        "confidence": "verified_2022",
        "enabled": True,
        "source": "Owner-MY2022-Capture",
        "note": "HV battery charge (Win) and discharge (Wout) power limits in kW.",
        "signals": [
            {
                "id": "MY22_HV_WIN_KW",
                "name": "HV battery charge power limit (Win)",
                "fmt": {"bix": 0, "len": 16, "mul": 0.01, "div": 1, "add": -327.68, "unit": "kW"},
                "role": "HV_WIN_KW",
            },
            {
                "id": "MY22_HV_WOUT_KW",
                "name": "HV battery discharge power limit (Wout)",
                "fmt": {"bix": 16, "len": 16, "mul": 0.01, "div": 1, "add": -327.68, "unit": "kW"},
                "role": "HV_WOUT_KW",
            },
        ],
    },
    {
        "hdr": "7D2",
        "rax": "7DA",
        "cmd": {"22": "180B"},
        "tier": "slow",
        "confidence": "verified_2022",
        "enabled": True,
        "source": "Owner-MY2022-Capture",
        "note": "HV battery intake air temperature on 7D2.",
        "signals": [
            {
                "id": "MY22_HV_INTAKE_C",
                "name": "HV battery intake air temperature",
                "fmt": {"bix": 0, "len": 16, "mul": 19531, "div": 5000000, "add": -50, "unit": "celsius"},
                "role": "HV_INTAKE_C",
            },
        ],
    },
    {
        "hdr": "7D2",
        "rax": "7DA",
        "cmd": {"22": "1809"},
        "tier": "slow",
        "confidence": "verified_2022",
        "enabled": True,
        "source": "Owner-MY2022-Capture",
        "note": "10 NiMH HV battery block voltages (5x12-cell + 5x24-cell = 180 cells).",
        "signals": [
            {
                "id": f"MY22_HV_BLK_V_{i}",
                "name": f"HV battery block {i} voltage",
                "fmt": {"bix": (i - 1) * 16, "len": 16, "mul": 5, "div": 4096, "add": 0, "unit": "volts"},
                "role": f"HV_BLK_V_{i}",
            }
            for i in range(1, 11)
        ],
    },
    {
        "hdr": "7D2",
        "rax": "7DA",
        "cmd": {"22": "180A"},
        "tier": "slow",
        "confidence": "verified_2022",
        "enabled": True,
        "source": "Owner-MY2022-Capture",
        "note": "HV battery block min/max index and normalized 12-cell min/max voltages.",
        "signals": [
            {
                "id": "MY22_HV_BLK_MIN_IDX",
                "name": "HV battery weakest block index (0-based)",
                "fmt": {"bix": 8, "len": 8, "mul": 1, "div": 1, "add": 0, "unit": ""},
                "role": "HV_BLK_MIN_IDX",
            },
            {
                "id": "MY22_HV_BLK_MAX_IDX",
                "name": "HV battery strongest block index (0-based)",
                "fmt": {"bix": 16, "len": 8, "mul": 1, "div": 1, "add": 0, "unit": ""},
                "role": "HV_BLK_MAX_IDX",
            },
            {
                "id": "MY22_HV_BLK_MIN_V",
                "name": "HV battery normalized min block voltage",
                "fmt": {"bix": 24, "len": 16, "mul": 5, "div": 4096, "add": 0, "unit": "volts"},
                "role": "HV_BLK_MIN_V",
            },
            {
                "id": "MY22_HV_BLK_MAX_V",
                "name": "HV battery normalized max block voltage",
                "fmt": {"bix": 40, "len": 16, "mul": 5, "div": 4096, "add": 0, "unit": "volts"},
                "role": "HV_BLK_MAX_V",
            },
        ],
    },
    {
        "hdr": "7D2",
        "rax": "7DA",
        "cmd": {"22": "1813"},
        "tier": "slow",
        "confidence": "verified_2022",
        "enabled": True,
        "source": "Owner-MY2022-Capture",
        "note": "10 NiMH HV battery block internal resistances (mOhm).",
            "signals": [
                {
                    "id": f"MY22_HV_BLK_R_{i}",
                    "name": f"HV battery block {i} internal resistance",
                    "fmt": {"bix": (i - 1) * 8, "len": 8, "mul": 1, "div": 1, "add": 0, "unit": "mOhm"},
                    "role": f"HV_BLK_R_{i}",
                }
                for i in range(1, 11)
            ],
        },
        {
            "hdr": "750",
            "rax": "758",
            "eax": "2A",
            "fcm1": True,
            "cmd": {"21": "32"},
            "tier": "background",
            "confidence": "verified_2022",
            "enabled": True,
            "source": "Owner-MY2022-Capture",
            "note": "TPMS 4 tire low-pressure warning thresholds (bar) via extended addressing 750:2A (verified Dec 4 capture).",
            "signals": [
                {
                    "id": f"MY22_TPMS_THR_{i}",
                    "name": f"TPMS tire {i} warning threshold",
                    "fmt": {"bix": (i - 1) * 8, "len": 8, "mul": 1, "div": 58, "add": -0.5, "nullmin": 0, "unit": "bars"},
                    "role": f"TPMS_THRESHOLD_{i}_BAR",
                }
                for i in range(1, 5)
            ],
        },
]


def main():
    sets = {n: json.loads((REF / f"{n}.json").read_text(encoding="utf-8"))["commands"] for n in (SAE, COROLLA, UX)}
    commands = []
    for src, src_hdr, svc, pid, hdr, rax, tier, conf, enabled, roles, note in SPEC:
        found = [c for c in sets[src] if c["hdr"] == src_hdr and c["cmd"] == {svc: pid}]
        assert len(found) == 1, f"{src} {src_hdr} {svc}{pid}: {len(found)} matches"
        c = found[0]
        signals = []
        for s in c["signals"]:
            role = roles.get(s["id"]) if isinstance(roles, dict) else None
            if isinstance(roles, dict) and role is None:
                continue
            override = FMT_OVERRIDES.get((src, src_hdr, svc, pid, s["id"]))
            if override is not None:
                fmt = dict(override)
            else:
                fmt = {k: v for k, v in s["fmt"].items() if k in ("bix", "len", "mul", "div", "add", "sign", "unit", "nullmin", "nullmax")}
            sig = {"id": s["id"], "name": s.get("name", s["id"]), "fmt": fmt}
            if role:
                sig["role"] = role
            signals.append(sig)
        if isinstance(roles, dict):
            assert len(signals) == len(roles), f"{src} {svc}{pid}: missing {set(roles) - {s['id'] for s in signals}}"
        cmd = {"hdr": hdr or c["hdr"], "rax": rax or c["rax"], "cmd": {svc: pid}, "tier": tier,
               "confidence": conf, "enabled": enabled, "source": src}
        if c.get("eax"):
            cmd["eax"] = c["eax"]
            cmd["fcm1"] = True
        elif c.get("fcm1"):
            cmd["fcm1"] = True
        if note:
            cmd["note"] = note
        cmd["signals"] = signals
        commands.append(cmd)
    commands.extend(CUSTOM_COMMANDS)
    profile = {
        "id": "corolla_2022_20l",
        "name": "Toyota Corolla Hybrid 2.0L (E210, M20A-FXS) MY2022",
        "license": "Signal definitions derived from OBDb (github.com/OBDb), CC-BY-SA-4.0",
        "commands": commands,
    }
    lines = ['{', f'  "id": {json.dumps(profile["id"])},', f'  "name": {json.dumps(profile["name"])},',
             f'  "license": {json.dumps(profile["license"])},', '  "commands": [']
    lines.append(",\n".join("    " + json.dumps(c) for c in commands))
    lines += ['  ]', '}']
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"wrote {OUT.name}: {len(commands)} commands, {sum(len(c['signals']) for c in commands)} signals")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Builds core/src/main/resources/profiles/corolla_2022_20l.json from the OBDb
signalsets in reference/obdb/ so formulas are copied, never retyped.

Confidence levels:
  verified_2022  - response captured on a MY2022 Corolla Hybrid (OBDb test cases)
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

# (source, source hdr, service, pid, hdr override, rax override, tier, confidence, enabled, {signal id: role}, note)
SPEC = [
    # --- Baseline: standard SAE J1979 PIDs, all confirmed on a MY2022 Corolla Hybrid ---
    (SAE, "7E0", "01", "0C", "7E0", "7E8", "fast", "verified_2022", True, {"RPM": "ICE_RPM"}, None),
    (SAE, "7E0", "01", "0D", "7E0", "7E8", "fast", "verified_2022", True, {"VSS": "SPEED_KMH"}, None),
    (SAE, "7E0", "01", "62", "7E0", "7E8", "fast", "verified_2022", True, {"TQ_ACT": "ICE_TORQUE_PCT"}, None),
    (SAE, "7E0", "01", "9D", "7E0", "7E8", "fast", "verified_2022", True, {"FUEL_RATE_ALT": "FUEL_RATE_GS"}, None),
    (SAE, "7E0", "01", "9A", "7E2", "7EA", "fast", "verified_2022", True,
     {"HEV_BATT_V": "HV_VOLTAGE", "HEV_BATT_A": "HV_CURRENT"},
     "Hybrid ECU answers Mode 01 on 7E2. Current sign convention must be confirmed on the car."),
    (SAE, "7E0", "01", "5B", "7E2", "7EA", "medium", "verified_2022", True, {"BAT_SOC": "HV_SOC"}, None),
    (SAE, "7E0", "01", "49", "7E2", "7EA", "medium", "verified_2022", True, {"APP_D": "ACCEL_PEDAL"}, None),
    (SAE, "7E0", "01", "10", "7E0", "7E8", "medium", "verified_2022", True, {"MAF": "MAF_GS"}, None),
    (SAE, "7E0", "01", "05", "7E0", "7E8", "slow", "verified_2022", True, {"ECT": "COOLANT_C"}, None),
    (SAE, "7E0", "01", "3C", "7E0", "7E8", "slow", "verified_2022", True, {"CATEMP11": "CATALYST_C"}, None),
    (SAE, "7E0", "01", "46", "7E0", "7E8", "slow", "verified_2022", True, {"AAT": "AMBIENT_C"}, None),
    (SAE, "7E0", "01", "42", "7E0", "7E8", "slow", "verified_2022", True, {"VPWR": "AUX_V"}, None),
    (SAE, "7E0", "01", "63", "7E0", "7E8", "slow", "verified_2022", True, {"TQ_REF": "ICE_TORQUE_REF_NM"}, None),

    # --- Enhanced: Toyota UDS / Mode 21, need the car probe before they can be trusted ---
    (COROLLA, "7D2", "22", "10A1", None, None, "fast", "sibling_tested", True,
     {"COROLLAHYBRID_RPM_7D2": "MG2_RPM", "COROLLAHYBRID_TQ": "MG2_TORQUE_NM"}, None),
    (COROLLA, "7B0", "21", "07", None, None, "fast", "unverified", True,
     {"COROLLAHYBRID_WHEEL_CYLINDER_PRESSURE": "BRAKE_PRESSURE_V"}, "Friction brake signal for the brake coach."),
    (COROLLA, "7B0", "21", "48", None, None, "fast", "sibling_tested", True,
     {"COROLLAHYBRID_FR_REGEN_OPERATION": "REGEN_TORQUE_NM"}, None),
    (COROLLA, "7B0", "21", "1F", None, None, "fast", "sibling_tested", True,
     {"COROLLAHYBRID_STOP_LIGHT_SW": "STOP_LIGHT"}, None),
    (COROLLA, "7D2", "22", "106E", None, None, "medium", "sibling_tested", True, {"COROLLAHYBRID_AC_POWER_CONS": "AC_KW"}, None),
    (COROLLA, "7D2", "22", "1829", None, None, "slow", "unverified", True, {"COROLLAHYBRID_HVBAT_MAX_T": "HV_TEMP_MAX_C"}, None),
    (COROLLA, "7D2", "22", "182A", None, None, "slow", "unverified", True, {"COROLLAHYBRID_HVBAT_MIN_T": "HV_TEMP_MIN_C"}, None),
    (COROLLA, "7D2", "22", "1802", None, None, "slow", "sibling_tested", True, {"COROLLAHYBRID_HYBRID_BAT_1_FAN": "HV_FAN_PCT"}, None),
    (COROLLA, "7D2", "22", "10A4", None, None, "slow", "sibling_tested", True, {"COROLLAHYBRID_GEN_INVERTER_T": "INV_GEN_C"}, None),
    (COROLLA, "7D2", "22", "10A5", None, None, "slow", "sibling_tested", True, {"COROLLAHYBRID_MOTOR_INVERTER_T": "INV_MOTOR_C"}, None),
    (COROLLA, "7D2", "22", "10A7", None, None, "slow", "sibling_tested", True, {"COROLLAHYBRID_BOOSTING_CONV_T_HI": "BOOST_CONV_C"}, None),
    (COROLLA, "7D2", "22", "10B2", None, None, "slow", "sibling_tested", True, {"COROLLAHYBRID_INVRT_COOLANT_T": "INV_COOLANT_C"}, None),
    (COROLLA, "7D2", "22", "1040", None, None, "slow", "sibling_tested", True, {"COROLLAHYBRID_TRANSAXLE_OIL_T": "TRANSAXLE_OIL_C"}, None),
    (UX, "700", "22", "1F5C", None, None, "slow", "sibling_tested", True, {"UX_EOT_V2": "OIL_C"}, None),
    (COROLLA, "7C0", "22", "1022", None, None, "slow", "sibling_tested", True, {"COROLLAHYBRID_FLV": "FUEL_LEVEL_L"},
     "Reported unsupported (without flow control) on the OBDb MY2022 sample."),

    # --- Alternates for baseline signals: disabled until the probe shows they are better ---
    (COROLLA, "7D2", "22", "1F9A", None, None, "fast", "sibling_tested", False,
     {"COROLLAHYBRID_HVBAT_V": "HV_VOLTAGE", "COROLLAHYBRID_HVBAT_C": "HV_CURRENT"}, "Alternate for 01 9A."),
    (COROLLA, "7D2", "22", "1F5B", None, None, "medium", "unverified", False, {"COROLLAHYBRID_SOC": "HV_SOC"},
     "Listed as unsupported on the OBDb MY2022 sample; alternate for 01 5B."),
    (COROLLA, "7D2", "22", "1069", None, None, "fast", "sibling_tested", False,
     {"COROLLAHYBRID_MOTOR_REGENERATIVE_BREAK": "REGEN_TORQUE_NM"}, "OBDb labels this kW; unit unresolved. Alternate for 7B0 21 48."),
    (UX, "7E0", "21", "49", None, None, "fast", "unverified", False, {"UX_ACT_ENG_TQ": "ICE_TORQUE_NM"},
     "Direct Nm torque; alternate for 01 62 x 01 63."),
    (UX, "700", "22", "F19D", None, None, "fast", "unverified", False, {"UX_ENG_FUEL_RATE": "FUEL_RATE_GS"}, "Alternate for 01 9D."),

    # --- On demand: parked diagnostics only ---
    (COROLLA, "747", "22", "182E", None, None, "ondemand", "unverified", True, "CELLS", "HV cell/block voltages; count must be detected from response length."),
    (COROLLA, "747", "22", "1814", None, None, "ondemand", "unverified", True, "ALL", "Per-sensor HV battery temperatures."),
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
            fmt = {k: v for k, v in s["fmt"].items() if k in ("bix", "len", "mul", "div", "add", "sign", "unit", "nullmin", "nullmax")}
            sig = {"id": s["id"], "name": s.get("name", s["id"]), "fmt": fmt}
            if role:
                sig["role"] = role
            signals.append(sig)
        if isinstance(roles, dict):
            assert len(signals) == len(roles), f"{src} {svc}{pid}: missing {set(roles) - {s['id'] for s in signals}}"
        cmd = {"hdr": hdr or c["hdr"], "rax": rax or c["rax"], "cmd": {svc: pid}, "tier": tier,
               "confidence": conf, "enabled": enabled, "source": src}
        if note:
            cmd["note"] = note
        cmd["signals"] = signals
        commands.append(cmd)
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

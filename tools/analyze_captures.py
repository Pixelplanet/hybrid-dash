#!/usr/bin/env python3
"""Offline calibration analyzer for HybridDash probe JSONs and driving CSV logs.

Usage:
  python tools/analyze_captures.py
  python tools/analyze_captures.py reference/captures/probe-*.json reference/captures/log-*.csv
"""
from __future__ import annotations

import argparse
import csv
import glob
import json
import math
import statistics
import sys
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
CAPTURES_DIR = ROOT / "reference" / "captures"
PROFILE_PATH = ROOT / "core" / "src" / "main" / "resources" / "profiles" / "corolla_2022_20l.json"

DCDC_PIDS = ("111C", "111D", "111E", "111F", "15F7", "15EE", "15F8")


def _percentile(sorted_vals: list[float], pct: float) -> float:
    if not sorted_vals:
        raise ValueError("Empty sequence")
    if len(sorted_vals) == 1:
        return sorted_vals[0]
    idx = (len(sorted_vals) - 1) * (pct / 100.0)
    lo = math.floor(idx)
    hi = math.ceil(idx)
    if lo == hi:
        return sorted_vals[lo]
    return sorted_vals[lo] + (sorted_vals[hi] - sorted_vals[lo]) * (idx - lo)


def _stats_line(vals: list[float], unit: str = "") -> str:
    if not vals:
        return "no samples"
    s = sorted(vals)
    u = f" {unit}".rstrip()
    return (
        f"n={len(s)} min={s[0]:.2f}{u} p10={_percentile(s, 10):.2f}{u} "
        f"p50={_percentile(s, 50):.2f}{u} p90={_percentile(s, 90):.2f}{u} max={s[-1]:.2f}{u}"
    )


def _load_profile_keys() -> tuple[set[tuple[str, str, str]], set[tuple[str, str, str]]]:
    profile = json.loads(PROFILE_PATH.read_text(encoding="utf-8"))
    keys: set[tuple[str, str, str]] = set()
    rax_keys: set[tuple[str, str, str]] = set()
    for cmd in profile.get("commands", []):
        svc, pid = next(iter(cmd["cmd"].items()))
        keys.add((cmd["hdr"].upper(), svc.upper(), pid.upper()))
        rax_keys.add((cmd["rax"].upper(), svc.upper(), pid.upper()))
    return keys, rax_keys


def analyze_probe_files(probe_paths: list[Path]) -> str:
    """Summarize probe JSON reports: adapter info, profile hits, DC-DC comparison, NiMH bytes, and new PIDs."""
    if not probe_paths:
        return "No probe JSON files found."

    profile_keys, profile_rax_keys = _load_profile_keys()
    lines: list[str] = ["=== PROBE JSON ANALYSIS ==="]
    dcdc_rows: list[tuple[str, dict[str, str]]] = []

    for path in probe_paths:
        report = json.loads(path.read_text(encoding="utf-8"))
        label = report.get("tag") or path.name
        adapter = report.get("adapter") or {}
        bm = report.get("mode01_bitmaps") or {}
        vin = report.get("vin") or {}
        cmds = report.get("commands", [])

        lines.append(f"\n--- {path.name} (tag={report.get('tag')}, set={report.get('set')}) ---")
        lines.append(
            f"Adapter: ATI={adapter.get('ati')} | STI={adapter.get('sti')} | STDI={adapter.get('stdi')} | "
            f"V={adapter.get('atrv')} | ATDPN={adapter.get('atdpn')}"
        )
        if bm:
            fb = bm.get("protocol_fallback")
            fb_str = f" | fallback={fb} ({bm.get('protocol_after_fallback')})" if fb else ""
            lines.append(f"VIN: {vin.get('vin') or vin.get('outcome')}{fb_str}")
            for ecu, pids in sorted((bm.get("supported_by_ecu") or {}).items()):
                lines.append(f"  Mode01 {ecu}: {len(pids)} PIDs -> {', '.join(pids[:16])}{' ...' if len(pids) > 16 else ''}")
        lines.append(f"Summary: {report.get('summary', {})}")

        profile_ok: list[str] = []
        profile_fail: list[str] = []
        fc_rescues: list[str] = []
        alt_hits: list[str] = []
        new_u_hits: list[str] = []
        dcdc_vals: dict[str, str] = {}

        for rec in cmds:
            hdr = str(rec.get("hdr", "")).upper()
            rax = str(rec.get("rax", "")).upper()
            svc = str(rec.get("service", "")).upper()
            pid = str(rec.get("pid", "")).upper()
            eax = rec.get("eax")
            outcome = rec.get("outcome")
            tag_cmd = f"{hdr} {svc}{pid}" + (f":{eax}" if eax else "")

            if rec.get("flow_control") == "explicit_rescue":
                fc_rescues.append(tag_cmd)
            if rec.get("alternate_for") and outcome == "data":
                alt_hits.append(f"{tag_cmd} (alt for {rec['alternate_for']})")

            is_profile = (hdr, svc, pid) in profile_keys or (hdr == "7DF" and (rax, svc, pid) in profile_rax_keys)
            if is_profile and not eax:
                if outcome == "data":
                    decoded = ", ".join(f"{k}={v['value']}{v['unit']}" for k, v in rec.get("decoded", {}).items())
                    profile_ok.append(f"{tag_cmd}: {decoded or rec.get('data_hex', '')}")
                else:
                    nrc = f" ({rec.get('nrc_hex')})" if rec.get("nrc_hex") else ""
                    profile_fail.append(f"{tag_cmd}: {outcome}{nrc}")
            elif outcome == "data" and svc in ("21", "22") and not rec.get("alternate_for"):
                if not (svc == "22" and pid in DCDC_PIDS and hdr in ("7D2", "7E2")):
                    decoded = ", ".join(f"{k}={v['value']}{v['unit']}" for k, v in rec.get("decoded", {}).items())
                    new_u_hits.append(f"{tag_cmd} [{rec.get('source', '')}]: {decoded or rec.get('data_hex', '')}")

            if outcome == "data" and (hdr, svc, pid) in (("7E0", "01", "42"), ("7DF", "01", "42")) and rax == "7E8":
                vpwr = rec.get("decoded", {}).get("VPWR")
                if vpwr:
                    dcdc_vals["0142_VPWR"] = f"{vpwr['value']}V"
            if outcome == "data" and svc == "22" and pid in DCDC_PIDS and hdr in ("7D2", "7E2"):
                decoded = rec.get("decoded", {})
                if decoded:
                    first_val = next(iter(decoded.values()))
                    dcdc_vals[f"{hdr}_{pid}"] = f"{first_val['value']}{first_val['unit']}"
                else:
                    dcdc_vals[f"{hdr}_{pid}"] = rec.get("data_hex", "")

            if hdr in ("747",) and svc == "22" and pid in ("182E", "1814") and outcome == "data":
                data_hex = rec.get("data_hex", "")
                raw_bytes = bytes.fromhex(data_hex) if data_hex else b""
                words = [
                    int.from_bytes(raw_bytes[i : i + 2], "big")
                    for i in range(0, len(raw_bytes) - 1, 2)
                ]
                lines.append(
                    f"  NiMH {tag_cmd}: {len(raw_bytes)} bytes ({len(words)} x 16-bit words) "
                    f"words_preview={words[:12]}{' ...' if len(words) > 12 else ''}"
                )
                lines.append(f"    raw_hex={data_hex}")

        if dcdc_vals:
            dcdc_rows.append((str(label), dcdc_vals))

        lines.append(f"  Profile answered ({len(profile_ok)}):")
        for item in profile_ok:
            lines.append(f"    + {item}")
        if profile_fail:
            lines.append(f"  Profile failed ({len(profile_fail)}):")
            for item in profile_fail:
                lines.append(f"    - {item}")
        if fc_rescues:
            lines.append(f"  Explicit FC rescues: {', '.join(fc_rescues)}")
        if alt_hits:
            lines.append(f"  Alternate ECU hits: {', '.join(alt_hits)}")
        if new_u_hits:
            lines.append(f"  Other answering sibling PIDs ({len(new_u_hits)}):")
            for item in new_u_hits[:40]:
                lines.append(f"    * {item}")
            if len(new_u_hits) > 40:
                lines.append(f"    * ... and {len(new_u_hits) - 40} more")

    if dcdc_rows:
        lines.append("\n--- DC-DC Multi-Capture Comparison ---")
        all_cols = sorted({k for _, row in dcdc_rows for k in row})
        lines.append("  Capture | " + " | ".join(all_cols))
        for cap_label, row in dcdc_rows:
            lines.append(f"  {cap_label} | " + " | ".join(row.get(c, "-") for c in all_cols))

    return "\n".join(lines)


def _to_float(val: str | None) -> float | None:
    if val is None or val == "":
        return None
    try:
        return float(val)
    except ValueError:
        return None


def _pick_col(fieldnames: list[str], *candidates: str) -> str | None:
    for cand in candidates:
        if cand in fieldnames:
            return cand
    return None


def analyze_csv_logs(csv_paths: list[Path]) -> str:
    """Analyze driving or stationary CSV calibration logs."""
    if not csv_paths:
        return "No CSV log files found."

    lines: list[str] = ["=== CSV CALIBRATION LOG ANALYSIS ==="]
    for path in csv_paths:
        with open(path, newline="", encoding="utf-8") as fh:
            reader = csv.DictReader(fh)
            fieldnames = list(reader.fieldnames or [])
            rows = list(reader)

        lines.append(f"\n--- {path.name} ({len(rows)} rows) ---")
        meta_path = path.with_suffix(".meta.json")
        if meta_path.exists():
            meta = json.loads(meta_path.read_text(encoding="utf-8"))
            lines.append(
                f"Meta: tag={meta.get('tag')} | reconnects={meta.get('reconnects', 0)} | "
                f"avg_rps={meta.get('avg_req_per_sec')} | dropped={meta.get('dropped', [])}"
            )
        if not rows:
            continue

        elapsed_vals = [v for r in rows if (v := _to_float(r.get("elapsed_s"))) is not None]
        rps_vals = [v for r in rows if (v := _to_float(r.get("req_per_sec"))) is not None]
        spd_col = _pick_col(fieldnames, "7E0_010D_VSS", "7DF_010D_VSS")
        rpm_col = _pick_col(fieldnames, "7E0_010C_RPM", "7DF_010C_RPM")
        app_col = _pick_col(fieldnames, "7E2_0149_APP_D", "7DF_0149_APP_D")
        hv_a_col = _pick_col(fieldnames, "7E2_019A_HEV_BATT_A", "7DF_019A_HEV_BATT_A", "7D2_221F9A_COROLLAHYBRID_HVBAT_C")
        stop_col = _pick_col(fieldnames, "7B0_211F_COROLLAHYBRID_STOP_LIGHT_SW")
        brk_v_col = _pick_col(fieldnames, "7B0_2107_COROLLAHYBRID_WHEEL_CYLINDER_PRESSURE")
        regen_48_col = _pick_col(fieldnames, "7B0_2148_COROLLAHYBRID_FR_REGEN_OPERATION")
        regen_69_col = _pick_col(fieldnames, "7D2_221069_COROLLAHYBRID_MOTOR_REGENERATIVE_BREAK")
        mg2_tq_col = _pick_col(fieldnames, "7D2_2210A1_COROLLAHYBRID_TQ")
        ect_col = _pick_col(fieldnames, "7E0_0105_ECT", "7DF_0105_ECT")
        vpwr_col = _pick_col(fieldnames, "7E0_0142_VPWR", "7DF_0142_VPWR")
        dcdc_a_col = _pick_col(fieldnames, "7D2_22111C_COROLLAHYBRID_DC_DC_CONV_OUTPUT", "7E2_22111C_COROLLAHYBRID_DC_DC_CONV_OUTPUT")
        dcdc_v_col = _pick_col(fieldnames, "7D2_22111D_COROLLAHYBRID_DC_DC_CONV_LOW_SIDE_V", "7E2_22111D_COROLLAHYBRID_DC_DC_CONV_LOW_SIDE_V")

        speeds = [v for r in rows if spd_col and (v := _to_float(r.get(spd_col))) is not None]
        moving_pct = (sum(1 for s in speeds if s > 1.0) / len(speeds) * 100.0) if speeds else 0.0
        duration_s = max(elapsed_vals) if elapsed_vals else 0.0
        avg_rps = statistics.fmean(rps_vals) if rps_vals else 0.0
        med_rps = statistics.median(rps_vals) if rps_vals else 0.0
        lines.append(
            f"Session: duration={duration_s:.1f}s | rps avg={avg_rps:.1f} med={med_rps:.1f} | "
            f"max_speed={max(speeds) if speeds else 0.0:.1f} km/h | moving={moving_pct:.1f}%"
        )

        # HV current sign check
        if hv_a_col:
            accel_a: list[float] = []
            brake_a: list[float] = []
            prev_spd: float | None = None
            for r in rows:
                a = _to_float(r.get(hv_a_col))
                spd = _to_float(r.get(spd_col)) if spd_col else None
                app = _to_float(r.get(app_col)) if app_col else None
                stop = _to_float(r.get(stop_col)) if stop_col else None
                spd_delta = (spd - prev_spd) if (spd is not None and prev_spd is not None) else 0.0
                if spd is not None:
                    prev_spd = spd
                if a is None:
                    continue
                if (app is not None and app > 25.0) or spd_delta > 0.5:
                    accel_a.append(a)
                if (stop is not None and stop > 0.5) or (spd_delta < -0.5 and (spd or 0.0) > 5.0):
                    brake_a.append(a)
            lines.append(f"HV current ({hv_a_col}):")
            lines.append(f"  Accel/discharge samples: {_stats_line(accel_a, 'A')}")
            lines.append(f"  Brake/regen samples:     {_stats_line(brake_a, 'A')}")
            if accel_a and brake_a:
                sign_ok = statistics.fmean(accel_a) > 0 and statistics.fmean(brake_a) < 0
                lines.append(f"  Sign convention (+=discharge, -=regen): {'CONFIRMED' if sign_ok else 'CHECK MANUALLY'}")

        # Brake coach calibration
        if brk_v_col:
            resting_v: list[float] = []
            braking_v: list[float] = []
            for r in rows:
                v = _to_float(r.get(brk_v_col))
                stop = _to_float(r.get(stop_col)) if stop_col else None
                if v is None:
                    continue
                if stop is not None and stop > 0.5:
                    braking_v.append(v)
                elif stop is not None:
                    resting_v.append(v)
            lines.append(f"Brake pressure ({brk_v_col}):")
            lines.append(f"  Released (stop_light=0): {_stats_line(resting_v, 'V')}")
            lines.append(f"  Pressed  (stop_light=1): {_stats_line(braking_v, 'V')}")

        # Regen unit check (7D2 221069)
        if regen_69_col:
            v69: list[float] = []
            v48: list[float] = []
            ratios: list[float] = []
            for r in rows:
                x69 = _to_float(r.get(regen_69_col))
                x48 = _to_float(r.get(regen_48_col)) if regen_48_col else None
                stop = _to_float(r.get(stop_col)) if stop_col else None
                if x69 is not None and (stop is None or stop > 0.5 or abs(x69) > 1.0):
                    v69.append(x69)
                    if x48 is not None and abs(x48) > 1.0:
                        v48.append(x48)
                        ratios.append(x69 / x48)
            lines.append(f"Regen unit check ({regen_69_col}): {_stats_line(v69)}")
            if v48:
                lines.append(f"  7B0 2148 reference: {_stats_line(v48, 'Nm')} | ratio 1069/2148={_stats_line(ratios)}")
            if mg2_tq_col:
                mg2_vals = [v for r in rows if (v := _to_float(r.get(mg2_tq_col))) is not None]
                lines.append(f"  MG2 torque ({mg2_tq_col}): {_stats_line(mg2_vals, 'Nm')}")

        # ICE kW & BSFC
        ice_kws = [v for r in rows if (v := _to_float(r.get("ice_kw"))) is not None]
        rpms = [v for r in rows if rpm_col and (v := _to_float(r.get(rpm_col))) is not None]
        bsfcs = [
            b
            for r in rows
            if (ik := _to_float(r.get("ice_kw"))) is not None and ik >= 2.0 and (b := _to_float(r.get("bsfc_gkwh"))) is not None
        ]
        if ice_kws or bsfcs:
            lines.append(f"ICE: max_kw={max(ice_kws) if ice_kws else 0.0:.2f} kW | max_rpm={max(rpms) if rpms else 0.0:.0f}")
            lines.append(f"  BSFC (ice_kw>=2kW): {_stats_line(bsfcs, 'g/kWh')}")

        # Warm-up trajectory
        if ect_col:
            ects = [v for r in rows if (v := _to_float(r.get(ect_col))) is not None]
            saw_running = False
            first_off_ect: float | None = None
            last_ect: float | None = None
            for r in rows:
                ect = _to_float(r.get(ect_col))
                rpm = _to_float(r.get(rpm_col)) if rpm_col else None
                if ect is not None:
                    last_ect = ect
                if rpm is not None:
                    if rpm > 500:
                        saw_running = True
                    elif saw_running and rpm < 50 and first_off_ect is None:
                        first_off_ect = last_ect
            if ects:
                off_str = f"{first_off_ect:.1f}C" if first_off_ect is not None else "not observed"
                lines.append(f"Warm-up ECT: start={ects[0]:.1f}C max={max(ects):.1f}C | first ICE-off ECT={off_str}")

        # 12 V & DC-DC
        vpwr_vals = [v for r in rows if vpwr_col and (v := _to_float(r.get(vpwr_col))) is not None]
        dcdc_kws = [v for r in rows if (v := _to_float(r.get("dcdc_kw"))) is not None]
        if vpwr_vals or dcdc_kws:
            lines.append(f"12V bus ({vpwr_col}): {_stats_line(vpwr_vals, 'V')}")
            if dcdc_a_col:
                da = [v for r in rows if (v := _to_float(r.get(dcdc_a_col))) is not None]
                lines.append(f"  DC-DC current: {_stats_line(da, 'A')}")
            if dcdc_v_col:
                dv = [v for r in rows if (v := _to_float(r.get(dcdc_v_col))) is not None]
                lines.append(f"  DC-DC low V:   {_stats_line(dv, 'V')}")
            if dcdc_kws:
                lines.append(f"  DC-DC power:   {_stats_line(dcdc_kws, 'kW')}")

        # Thermal summary
        temp_cols = [
            c
            for c in fieldnames
            if any(tok in c for tok in ("_ECT", "_CATEMP", "_AAT", "_T_", "_1829_", "_182A_", "_10A4_", "_10A5_", "_10A7_", "_10B2_", "_1040_", "_1F5C_", "_15F8_"))
            or c.endswith("_T")
        ]
        if temp_cols:
            temp_parts: list[str] = []
            for col in temp_cols:
                tvals = [v for r in rows if (v := _to_float(r.get(col))) is not None]
                if tvals:
                    short = col.split("_", 2)[-1]
                    temp_parts.append(f"{short}=[{min(tvals):.1f}..{max(tvals):.1f}C]")
            if temp_parts:
                lines.append("Temps: " + ", ".join(temp_parts))

    return "\n".join(lines)


def _discover_paths(raw_args: list[str]) -> tuple[list[Path], list[Path]]:
    candidates: list[Path] = []
    if not raw_args:
        if CAPTURES_DIR.exists():
            candidates = sorted(CAPTURES_DIR.iterdir())
    else:
        for item in raw_args:
            matches = glob.glob(item)
            if matches:
                candidates.extend(Path(m) for m in sorted(matches))
            else:
                candidates.append(Path(item))

    probes: list[Path] = []
    csvs: list[Path] = []
    for p in candidates:
        if p.suffix.lower() == ".json" and not p.name.endswith(".meta.json"):
            probes.append(p)
        elif p.suffix.lower() == ".csv":
            csvs.append(p)
    return probes, csvs


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Analyze HybridDash probe JSONs and driving CSV logs.")
    parser.add_argument("files", nargs="*", help="Capture files or globs (defaults to reference/captures/*).")
    args = parser.parse_args(argv)

    probes, csvs = _discover_paths(args.files)
    if not probes and not csvs:
        print("No probe JSON or CSV files found under reference/captures/ (or given arguments).")
        return 0

    if probes:
        print(analyze_probe_files(probes))
    if probes and csvs:
        print()
    if csvs:
        print(analyze_csv_logs(csvs))
    return 0


if __name__ == "__main__":
    sys.exit(main())

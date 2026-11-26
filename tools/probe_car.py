#!/usr/bin/env python3
"""Phase 2.0 laptop OBD probe & calibration logger for HybridDash (OBDLink LX over SPP).

Read-only on the vehicle bus: enforces the same whitelist as ObdSafety (services 01, 09, 21, 22).
Signal definitions and formulas are loaded directly from core/src/main/resources/profiles/ and
reference/obdb/*.json -- never hardcoded.

Usage examples:
  python tools/probe_car.py --list-ports
  python tools/probe_car.py --port COM5 --set profile
  python tools/probe_car.py --port COM5 --set all
  python tools/probe_car.py --port COM5 --set dcdc --tag ready-loads-off
  python tools/probe_car.py --port COM5 --log --include-dcdc --tag stationary-cal
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import re
import sys
import time
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Protocol

ROOT = Path(__file__).resolve().parent.parent
PROFILE_PATH = ROOT / "core" / "src" / "main" / "resources" / "profiles" / "corolla_2022_20l.json"
OBDB_DIR = ROOT / "reference" / "obdb"
OBDB_FILES = ("Toyota-Corolla-Hybrid.json", "Lexus-UX.json", "Toyota-C-HR.json")

READ_ONLY_SERVICES = frozenset({"01", "09", "21", "22"})
PID_RE = re.compile(r"^[0-9A-F]{2}([0-9A-F]{2})?$")
HEX_RE = re.compile(r"^[0-9A-F]+$")
HDR_RE = re.compile(r"^[0-9A-F]{3}$")
EAX_RE = re.compile(r"^[0-9A-F]{2}$")

ALLOWED_AT_RE = re.compile(
    r"^(?:ATZ|ATE0|ATL0|ATS0|ATH1|ATSP[06]|ATCAF1|ATAT1|ATST[0-9A-F]{2}|"
    r"ATI|STI|STDI|ATRV|ATDPN|ATSH[0-9A-F]{3}|ATCRA(?:[0-9A-F]{3})?|"
    r"ATFCSH[0-9A-F]{3}|ATFCSD300000|ATFCSM[01]|ATCEA(?:[0-9A-F]{2})?)$"
)

ELM_ERRORS = (
    "CAN ERROR",
    "BUS INIT",
    "BUS BUSY",
    "BUS ERROR",
    "FB ERROR",
    "DATA ERROR",
    "RX ERROR",
    "BUFFER FULL",
    "UNABLE TO CONNECT",
    "STOPPED",
    "LV RESET",
    "ACT ALERT",
    "ERR",
    "?",
)

ALT_UDS_ECUS = {
    "7D2": ("7E2", "7EA"),
    "7E2": ("7D2", "7DA"),
    "700": ("7E0", "7E8"),
    "7E0": ("700", "708"),
}

DCDC_TARGET_PIDS = ("111C", "111D", "111E", "111F", "15F7", "15EE", "15F8")

LOG_BASE_KEYS = (
    ("7E0", "01", "0C"),
    ("7E0", "01", "0D"),
    ("7E0", "01", "62"),
    ("7E0", "01", "9D"),
    ("7E0", "01", "42"),
    ("7E2", "01", "9A"),
    ("7E2", "01", "5B"),
    ("7E2", "01", "49"),
    ("7B0", "21", "07"),
    ("7B0", "21", "1F"),
    ("7D2", "22", "106E"),
)
LOG_DCDC_KEYS = (
    ("7D2", "22", "111C"),
    ("7D2", "22", "111D"),
    ("7D2", "22", "15F7"),
    ("7D2", "22", "15EE"),
)


def require_read_only(service: str, pid: str) -> None:
    """Enforce ObdSafety: only read-only diagnostic services 01, 09, 21, 22."""
    svc = service.upper()
    pid_up = pid.upper()
    if svc not in READ_ONLY_SERVICES:
        raise ValueError(f"Service {svc} is not on the read-only whitelist")
    if not PID_RE.fullmatch(pid_up):
        raise ValueError(f"Malformed PID '{pid}'")


def validate_outgoing_command(command: str) -> str:
    """Validate that an outgoing ELM/OBD command is either an allowed AT/ST command or a read-only OBD request."""
    cmd = command.strip().upper()
    if ALLOWED_AT_RE.fullmatch(cmd):
        return cmd
    if len(cmd) in (4, 6) and HEX_RE.fullmatch(cmd):
        require_read_only(cmd[:2], cmd[2:])
        return cmd
    raise ValueError(f"Blocked unsafe or unrecognized command: '{command}'")


@dataclass(frozen=True)
class ParsedFrames:
    payloads: dict[str, bytes]


@dataclass(frozen=True)
class ParsedNoData:
    pass


@dataclass(frozen=True)
class ParsedError:
    message: str


ParsedResponse = ParsedFrames | ParsedNoData | ParsedError


def elm_lines(text: str) -> list[str]:
    """Normalize ELM/STN output lines (matches ElmResponseParser.lines)."""
    out: list[str] = []
    for raw_line in text.replace("\r", "\n").split("\n"):
        cleaned = raw_line.replace(">", "").strip().upper()
        if cleaned:
            out.append(cleaned)
    return out


def parse_elm_response(text: str, extended_addressing: bool = False) -> ParsedResponse:
    """Parse ELM327/STN 11-bit CAN output with ATH1 and ATS0 into ISO-TP payloads keyed by CAN id."""
    lines = [line for line in elm_lines(text) if not line.startswith("SEARCHING")]
    if not lines or any(line == "NO DATA" for line in lines):
        return ParsedNoData()
    for line in lines:
        for err in ELM_ERRORS:
            if line == err or (len(err) > 1 and err in line):
                return ParsedError(line)

    pending: dict[str, list[Any]] = {}
    for line in lines:
        compact = line.replace(" ", "")
        if not HEX_RE.fullmatch(compact) or len(compact) < 5 or len(compact) % 2 == 0:
            return ParsedError(f"Unparseable line: {line}")
        can_id = compact[:3]
        frame = bytes.fromhex(compact[3:])
        if extended_addressing:
            if len(frame) < 2:
                return ParsedError(f"Short extended frame: {line}")
            frame = frame[1:]
        pci = frame[0]
        frame_type = pci >> 4
        if frame_type == 0:
            sf_len = pci & 0x0F
            data = frame[1 : 1 + sf_len]
            response_pending = len(data) == 3 and data[0] == 0x7F and data[2] == 0x78
            if not response_pending:
                pending[can_id] = [sf_len, bytearray(data)]
        elif frame_type == 1:
            if len(frame) < 2:
                return ParsedError(f"Short first frame: {line}")
            total = ((pci & 0x0F) << 8) | frame[1]
            pending[can_id] = [total, bytearray(frame[2:])]
        elif frame_type == 2:
            if can_id not in pending:
                return ParsedError(f"Orphan consecutive frame: {line}")
            pending[can_id][1].extend(frame[1:])
        else:
            return ParsedError(f"Unexpected PCI in: {line}")

    payloads: dict[str, bytes] = {}
    for can_id, (expected, buf) in pending.items():
        if len(buf) < expected:
            return ParsedError(f"Truncated response from {can_id} ({len(buf)}/{expected} bytes)")
        payloads[can_id] = bytes(buf[:expected])
    return ParsedFrames(payloads) if payloads else ParsedNoData()


def decode_signal(fmt: dict[str, Any], data: bytes) -> dict[str, Any] | None:
    """Decode one OBDb v3 signal from bytes after the service+PID echo (matches SignalCodec.decode)."""
    bix = int(fmt.get("bix", 0))
    length = int(fmt["len"])
    mul = float(fmt.get("mul", 1.0))
    div = float(fmt.get("div", 1.0))
    add = float(fmt.get("add", 0.0))
    sign = bool(fmt.get("sign", False))

    if length < 1 or length > 32 or bix + length > len(data) * 8:
        return None

    raw = 0
    for bit in range(bix, bix + length):
        raw = (raw << 1) | ((data[bit // 8] >> (7 - (bit % 8))) & 1)
    if sign and (raw & (1 << (length - 1))) != 0:
        raw -= 1 << length

    value = raw * mul / div + add
    nullmax = fmt.get("nullmax")
    nullmin = fmt.get("nullmin")
    if nullmax is not None and value >= float(nullmax):
        return None
    if nullmin is not None and value <= float(nullmin):
        return None

    result: dict[str, Any] = {
        "value": round(value, 6),
        "raw": raw,
        "unit": fmt.get("unit", ""),
    }
    mapping = fmt.get("map")
    if isinstance(mapping, dict):
        entry = mapping.get(str(raw))
        if isinstance(entry, dict):
            result["label"] = entry.get("value") or entry.get("description")
    return result


def decode_supported_pids(base_pid: int, data: bytes) -> list[str]:
    """Decode a 4-byte Mode 01 supported-PID bitmap starting at base_pid (0x00, 0x20, ...)."""
    if len(data) < 4:
        return []
    supported: list[str] = []
    for byte_idx in range(4):
        byte_val = data[byte_idx]
        for bit_idx in range(8):
            if byte_val & (1 << (7 - bit_idx)):
                pid_num = base_pid + byte_idx * 8 + bit_idx + 1
                supported.append(f"{pid_num:02X}")
    return supported


def decode_vin(data: bytes) -> str | None:
    """Decode a Mode 09 PID 02 VIN payload (bytes after 49 02 echo)."""
    if not data:
        return None
    raw = data[1:] if len(data) >= 18 and data[0] == 0x01 else data
    raw = raw.strip(b"\x00")
    chars = [chr(b) for b in raw if 0x20 <= b <= 0x7E]
    vin = "".join(chars).strip()
    return vin or None


class ElmTransport(Protocol):
    def exchange(self, command: str, timeout_s: float) -> str: ...
    def close(self) -> None: ...


class SerialTransport:
    """PySerial Bluetooth SPP transport for ELM327 / STN adapters."""

    def __init__(self, port: str, baudrate: int = 115200) -> None:
        try:
            import serial  # type: ignore[import-untyped]
        except ImportError as exc:
            raise RuntimeError(
                "pyserial is required for serial ports. Install with: "
                "python -m pip install -r tools/requirements-probe.txt"
            ) from exc
        self._serial = serial.Serial(
            port=port,
            baudrate=baudrate,
            timeout=0.1,
            write_timeout=2.0,
        )

    def exchange(self, command: str, timeout_s: float = 1.5) -> str:
        waiting = getattr(self._serial, "in_waiting", 0)
        if waiting:
            self._serial.read(waiting)
        self._serial.write((command + "\r").encode("ascii"))
        self._serial.flush()

        buf = bytearray()
        deadline = time.monotonic() + timeout_s
        while time.monotonic() < deadline:
            chunk = self._serial.read(self._serial.in_waiting or 1)
            if chunk:
                buf.extend(chunk)
                if b">" in buf:
                    return buf.decode("ascii", errors="replace")
        raise TimeoutError(f"Timeout waiting for '>' prompt after '{command}'")

    def close(self) -> None:
        self._serial.close()


def list_serial_ports() -> list[dict[str, str]]:
    """Return available serial ports on this machine."""
    try:
        from serial.tools import list_ports  # type: ignore[import-untyped]
    except ImportError as exc:
        raise RuntimeError(
            "pyserial is required to list serial ports. Install with: "
            "python -m pip install -r tools/requirements-probe.txt"
        ) from exc
    return [
        {
            "device": p.device,
            "description": p.description or "",
            "hwid": p.hwid or "",
        }
        for p in sorted(list_ports.comports(), key=lambda x: x.device)
    ]


class ElmSession:
    """Manages ELM327/STN initialization, header/filter/flow-control switching, and read-only queries."""

    def __init__(self, transport: ElmTransport, timeout_s: float = 1.5) -> None:
        self.transport = transport
        self.timeout_s = timeout_s
        self._hdr: str | None = None
        self._rax: str | None = None
        self._eax: str | None = None
        self._fc_explicit: bool = False
        self.protocol_fallback: str | None = None

    def _exchange(self, command: str, timeout_s: float | None = None) -> str:
        safe_cmd = validate_outgoing_command(command)
        return self.transport.exchange(safe_cmd, timeout_s or self.timeout_s)

    def _at(self, command: str, timeout_s: float | None = None) -> str:
        lines = elm_lines(self._exchange(command, timeout_s))
        return lines[-1] if lines else ""

    def _reset_bus_state(self) -> None:
        self._hdr = None
        self._rax = None
        self._eax = None
        self._fc_explicit = False

    def initialize(self, fast_stn_timeout: bool = False) -> dict[str, Any]:
        self._reset_bus_state()
        atz = elm_lines(self._exchange("ATZ", timeout_s=max(3.0, self.timeout_s)))

        init_sequence = ("ATE0", "ATL0", "ATS0", "ATH1", "ATSP6", "ATCAF1", "ATAT1", "ATST19")
        init_responses: dict[str, str] = {}
        warnings: list[str] = []
        for cmd in init_sequence:
            resp = self._at(cmd)
            init_responses[cmd] = resp
            if resp != "OK":
                warnings.append(f"{cmd} returned '{resp}' instead of 'OK'")

        ati = self._at("ATI")
        sti = self._at("STI")
        stdi = self._at("STDI")
        atrv = self._at("ATRV")
        atdpn = self._at("ATDPN")
        is_stn = sti.startswith("STN")

        if is_stn and fast_stn_timeout:
            st_resp = self._at("ATST0A")
            init_responses["ATST0A"] = st_resp
            if st_resp != "OK":
                warnings.append(f"ATST0A returned '{st_resp}' instead of 'OK'")

        return {
            "atz": atz,
            "init_responses": init_responses,
            "warnings": warnings,
            "ati": ati,
            "sti": sti,
            "stdi": stdi,
            "atrv": atrv,
            "atdpn": atdpn,
            "is_stn": is_stn,
        }

    def configure_target(
        self,
        hdr: str,
        rax: str | None,
        eax: str | None = None,
        explicit_fc: bool = False,
    ) -> tuple[bool, str | None]:
        hdr_up = hdr.upper()
        if not HDR_RE.fullmatch(hdr_up):
            raise ValueError(f"Invalid header '{hdr}'")
        rax_up = rax.upper() if rax else None
        if rax_up is not None and not HDR_RE.fullmatch(rax_up):
            raise ValueError(f"Invalid rax '{rax}'")
        eax_up = eax.upper() if eax else None
        if eax_up is not None and not EAX_RE.fullmatch(eax_up):
            raise ValueError(f"Invalid eax '{eax}'")

        if hdr_up != self._hdr:
            resp = self._at(f"ATSH{hdr_up}")
            if resp != "OK":
                self._reset_bus_state()
                return False, f"ATSH{hdr_up} returned '{resp}'"
            self._hdr = hdr_up

        target_rax = None if hdr_up == "7DF" else rax_up
        if target_rax != self._rax:
            cmd = f"ATCRA{target_rax}" if target_rax else "ATCRA"
            resp = self._at(cmd)
            if resp != "OK":
                self._reset_bus_state()
                return False, f"{cmd} returned '{resp}'"
            self._rax = target_rax

        if eax_up != self._eax:
            cmd = f"ATCEA{eax_up}" if eax_up else "ATCEA"
            resp = self._at(cmd)
            if resp != "OK":
                self._reset_bus_state()
                return False, f"{cmd} returned '{resp}'"
            self._eax = eax_up

        if explicit_fc:
            fc_cmds = (f"ATFCSH{hdr_up}", "ATFCSD300000", "ATFCSM1")
            for cmd in fc_cmds:
                resp = self._at(cmd)
                if resp != "OK":
                    self._fc_explicit = False
                    return False, f"{cmd} returned '{resp}'"
            self._fc_explicit = True
        elif self._fc_explicit:
            resp = self._at("ATFCSM0")
            if resp != "OK":
                self._fc_explicit = False
                return False, f"ATFCSM0 returned '{resp}'"
            self._fc_explicit = False

        return True, None

    def _single_query(
        self,
        hdr: str,
        rax: str | None,
        service: str,
        pid: str,
        eax: str | None = None,
        explicit_fc: bool = False,
        signals: list[dict[str, Any]] | None = None,
    ) -> dict[str, Any]:
        require_read_only(service, pid)
        svc_up = service.upper()
        pid_up = pid.upper()
        req = svc_up + pid_up

        t0 = time.perf_counter()
        ok, err = self.configure_target(hdr, rax, eax=eax, explicit_fc=explicit_fc)
        if not ok:
            elapsed_ms = round((time.perf_counter() - t0) * 1000.0, 2)
            return {
                "raw": "",
                "outcome": "adapter_error",
                "error": err or f"Failed addressing {hdr}",
                "elapsed_ms": elapsed_ms,
            }

        try:
            raw = self._exchange(req)
        except Exception as exc:
            elapsed_ms = round((time.perf_counter() - t0) * 1000.0, 2)
            self._reset_bus_state()
            return {
                "raw": "",
                "outcome": "adapter_error",
                "error": str(exc),
                "elapsed_ms": elapsed_ms,
            }

        elapsed_ms = round((time.perf_counter() - t0) * 1000.0, 2)
        parsed = parse_elm_response(raw, extended_addressing=bool(eax))
        if isinstance(parsed, ParsedNoData):
            return {"raw": raw, "outcome": "no_data", "elapsed_ms": elapsed_ms}
        if isinstance(parsed, ParsedError):
            return {"raw": raw, "outcome": "adapter_error", "error": parsed.message, "elapsed_ms": elapsed_ms}

        target_rax = rax.upper() if rax else None
        payload = parsed.payloads.get(target_rax) if target_rax else next(iter(parsed.payloads.values()), None)
        if payload is None:
            return {
                "raw": raw,
                "outcome": "no_data",
                "other_ecus": list(parsed.payloads.keys()),
                "elapsed_ms": elapsed_ms,
            }

        if len(payload) >= 3 and payload[0] == 0x7F:
            nrc = payload[2]
            return {
                "raw": raw,
                "outcome": "negative_response",
                "nrc": nrc,
                "nrc_hex": f"0x{nrc:02X}",
                "payload_hex": payload.hex().upper(),
                "elapsed_ms": elapsed_ms,
            }

        echo_hex = f"{(int(svc_up, 16) + 0x40):02X}{pid_up}"
        echo_bytes = bytes.fromhex(echo_hex)
        if not payload.startswith(echo_bytes):
            head = payload[: len(echo_bytes)].hex().upper()
            return {
                "raw": raw,
                "outcome": "adapter_error",
                "error": f"Unexpected response {head} to {req}",
                "payload_hex": payload.hex().upper(),
                "elapsed_ms": elapsed_ms,
            }

        data_bytes = payload[len(echo_bytes) :]
        decoded: dict[str, Any] = {}
        for sig in signals or ():
            val = decode_signal(sig["fmt"], data_bytes)
            if val is not None:
                decoded[sig["id"]] = val
        return {
            "raw": raw,
            "outcome": "data",
            "payload_hex": payload.hex().upper(),
            "data_hex": data_bytes.hex().upper(),
            "decoded": decoded,
            "elapsed_ms": elapsed_ms,
        }

    def probe_command(self, cmd_spec: dict[str, Any]) -> dict[str, Any]:
        hdr = cmd_spec["hdr"]
        rax = cmd_spec["rax"]
        eax = cmd_spec.get("eax")
        svc = cmd_spec["service"]
        pid = cmd_spec["pid"]
        fcm1 = bool(cmd_spec.get("fcm1", False))

        res = self._single_query(
            hdr, rax, svc, pid, eax=eax, explicit_fc=False, signals=cmd_spec.get("signals")
        )
        flow_control = "auto"
        retries = 0

        is_truncated = res["outcome"] == "adapter_error" and res.get("error", "").startswith("Truncated response")
        if is_truncated or (fcm1 and res["outcome"] == "no_data"):
            retries = 1
            fc_res = self._single_query(
                hdr, rax, svc, pid, eax=eax, explicit_fc=True, signals=cmd_spec.get("signals")
            )
            if fc_res["outcome"] in ("data", "negative_response"):
                flow_control = "explicit_rescue"
            else:
                flow_control = "explicit_failed"
            res = fc_res
        elif res["outcome"] == "adapter_error":
            retries = 1
            res = self._single_query(
                hdr, rax, svc, pid, eax=eax, explicit_fc=False, signals=cmd_spec.get("signals")
            )

        record: dict[str, Any] = {
            "hdr": hdr,
            "rax": rax,
            "service": svc,
            "pid": pid,
            "request": f"{svc}{pid}",
            "source": cmd_spec.get("source", ""),
            "fcm1_hint": fcm1,
            "flow_control": flow_control,
            "retries": retries,
        }
        if eax:
            record["eax"] = eax
        if cmd_spec.get("tier"):
            record["tier"] = cmd_spec["tier"]
        if cmd_spec.get("confidence"):
            record["confidence"] = cmd_spec["confidence"]
        if cmd_spec.get("alternate_for"):
            record["alternate_for"] = cmd_spec["alternate_for"]
        record.update(res)
        return record

    def probe_mode01_bitmaps(self) -> dict[str, Any]:
        ranges: list[dict[str, Any]] = []
        supported_by_ecu: dict[str, list[str]] = {}
        protocol_fallback: str | None = None
        protocol_after_fallback: str | None = None

        for base in (0x00, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xC0):
            pid = f"{base:02X}"
            ok, err = self.configure_target("7DF", None)
            if not ok:
                ranges.append({"request": f"01{pid}", "outcome": "adapter_error", "error": err})
                break

            t0 = time.perf_counter()
            raw = self._exchange(f"01{pid}")
            parsed = parse_elm_response(raw)

            if base == 0x00 and isinstance(parsed, ParsedError) and "UNABLE TO CONNECT" in parsed.message:
                self._at("ATSP0")
                protocol_fallback = "ATSP0"
                self.protocol_fallback = "ATSP0"
                raw = self._exchange(f"01{pid}")
                parsed = parse_elm_response(raw)
                protocol_after_fallback = self._at("ATDPN")

            elapsed_ms = round((time.perf_counter() - t0) * 1000.0, 2)
            entry: dict[str, Any] = {"request": f"01{pid}", "raw": raw, "elapsed_ms": elapsed_ms}

            if isinstance(parsed, ParsedNoData):
                entry["outcome"] = "no_data"
                ranges.append(entry)
                break
            if isinstance(parsed, ParsedError):
                entry["outcome"] = "adapter_error"
                entry["error"] = parsed.message
                ranges.append(entry)
                break

            entry["outcome"] = "data"
            ecus_here: dict[str, list[str]] = {}
            next_pid = f"{base + 0x20:02X}"
            continue_next = False
            expected_echo = bytes([0x41, base])
            for ecu_id, payload in parsed.payloads.items():
                if payload.startswith(expected_echo) and len(payload) >= 6:
                    pids = decode_supported_pids(base, payload[2:6])
                    ecus_here[ecu_id] = pids
                    bucket = supported_by_ecu.setdefault(ecu_id, [])
                    for p in pids:
                        if p not in bucket:
                            bucket.append(p)
                    if next_pid in pids:
                        continue_next = True
            entry["ecus"] = ecus_here
            ranges.append(entry)
            if not continue_next:
                break

        out: dict[str, Any] = {
            "ranges": ranges,
            "supported_by_ecu": supported_by_ecu,
        }
        if protocol_fallback:
            out["protocol_fallback"] = protocol_fallback
            out["protocol_after_fallback"] = protocol_after_fallback
        return out

    def probe_vin(self) -> dict[str, Any]:
        for hdr, rax in (("7DF", None), ("7E0", "7E8")):
            res = self._single_query(hdr, rax, "09", "02")
            if res["outcome"] == "data":
                payload = bytes.fromhex(res["payload_hex"])
                res["vin"] = decode_vin(payload[2:])
                res["hdr"] = hdr
                return res
            if hdr == "7E0":
                res["hdr"] = hdr
                return res
        return {"outcome": "no_data", "vin": None}


def _load_obdb_data() -> tuple[dict[tuple[str, str, str, str], bool], list[dict[str, Any]]]:
    fcm1_lookup: dict[tuple[str, str, str, str], bool] = {}
    commands: list[dict[str, Any]] = []
    seen: set[tuple[str, str, str, str]] = set()
    for fname in OBDB_FILES:
        data = json.loads((OBDB_DIR / fname).read_text(encoding="utf-8"))
        source = Path(fname).stem
        for raw_cmd in data.get("commands", []):
            hdr = raw_cmd["hdr"].upper()
            rax = raw_cmd["rax"].upper()
            eax = raw_cmd.get("eax", "").upper()
            fcm1 = bool(raw_cmd.get("fcm1", False))
            for svc, pid in raw_cmd.get("cmd", {}).items():
                svc_up = svc.upper()
                pid_up = pid.upper()
                key = (hdr, eax, svc_up, pid_up)
                fcm1_lookup[key] = fcm1_lookup.get(key, False) or fcm1
                if key in seen:
                    continue
                seen.add(key)
                commands.append(
                    {
                        "hdr": hdr,
                        "rax": rax,
                        "eax": eax or None,
                        "service": svc_up,
                        "pid": pid_up,
                        "source": source,
                        "fcm1": fcm1,
                        "signals": raw_cmd.get("signals", []),
                    }
                )
    return fcm1_lookup, commands


def _load_profile_list(fcm1_lookup: dict[tuple[str, str, str, str], bool]) -> list[dict[str, Any]]:
    profile = json.loads(PROFILE_PATH.read_text(encoding="utf-8"))
    out: list[dict[str, Any]] = []
    for raw_cmd in profile.get("commands", []):
        svc, pid = next(iter(raw_cmd["cmd"].items()))
        hdr = raw_cmd["hdr"].upper()
        rax = raw_cmd["rax"].upper()
        svc_up = svc.upper()
        pid_up = pid.upper()
        out.append(
            {
                "hdr": hdr,
                "rax": rax,
                "eax": None,
                "service": svc_up,
                "pid": pid_up,
                "tier": raw_cmd.get("tier"),
                "confidence": raw_cmd.get("confidence"),
                "source": raw_cmd.get("source", "profile"),
                "fcm1": fcm1_lookup.get((hdr, "", svc_up, pid_up), False),
                "signals": raw_cmd.get("signals", []),
            }
        )
    return out


def _expand_alt_ecus(commands: list[dict[str, Any]]) -> list[dict[str, Any]]:
    seen = {(c["hdr"], c.get("eax") or "", c["service"], c["pid"]) for c in commands}
    expanded = list(commands)
    for c in commands:
        if c["service"] != "22" or c.get("eax"):
            continue
        alt = ALT_UDS_ECUS.get(c["hdr"])
        if not alt:
            continue
        alt_hdr, alt_rax = alt
        key = (alt_hdr, "", c["service"], c["pid"])
        if key in seen:
            continue
        seen.add(key)
        alt_cmd = dict(c)
        alt_cmd["hdr"] = alt_hdr
        alt_cmd["rax"] = alt_rax
        alt_cmd["alternate_for"] = c["hdr"]
        expanded.append(alt_cmd)
    return expanded


def load_command_set(set_name: str, include_alt_ecu: bool = True) -> list[dict[str, Any]]:
    """Build the command list for --set profile | dcdc | all from repository JSONs."""
    fcm1_lookup, obdb_cmds = _load_obdb_data()
    profile_cmds = _load_profile_list(fcm1_lookup)

    if set_name == "profile":
        result = profile_cmds
    elif set_name == "dcdc":
        baseline_aux = [c for c in profile_cmds if (c["hdr"], c["service"], c["pid"]) == ("7E0", "01", "42")]
        by_key = {(c["hdr"], c.get("eax") or "", c["service"], c["pid"]): c for c in obdb_cmds}
        dcdc_cmds: list[dict[str, Any]] = []
        missing: list[str] = []
        for pid in DCDC_TARGET_PIDS:
            cmd = by_key.get(("7D2", "", "22", pid))
            if cmd is None:
                missing.append(pid)
            else:
                dcdc_cmds.append(cmd)
        if missing:
            raise RuntimeError(f"Missing DC-DC PIDs in reference/obdb: {missing}")
        result = baseline_aux + dcdc_cmds
    elif set_name == "all":
        result = list(profile_cmds)
        seen = {(c["hdr"], c.get("eax") or "", c["service"], c["pid"]) for c in result}
        for c in obdb_cmds:
            if c["service"] not in ("21", "22"):
                continue
            key = (c["hdr"], c.get("eax") or "", c["service"], c["pid"])
            if key not in seen:
                seen.add(key)
                result.append(c)
    else:
        raise ValueError(f"Unknown command set: {set_name}")

    return _expand_alt_ecus(result) if include_alt_ecu else result


def atomic_write_json(path: Path, payload: dict[str, Any]) -> None:
    """Write JSON atomically with brief retries for Windows file scanners."""
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = path.with_name(path.name + ".tmp")
    text = json.dumps(payload, indent=2) + "\n"
    with open(tmp_path, "w", encoding="utf-8") as fh:
        fh.write(text)
        fh.flush()
        os.fsync(fh.fileno())
    for attempt in range(4):
        try:
            os.replace(tmp_path, path)
            return
        except PermissionError:
            if attempt == 3:
                raise
            time.sleep(0.05 * (attempt + 1))


def run_probe(
    session: ElmSession,
    set_name: str,
    out_path: Path,
    include_alt_ecu: bool = True,
    tag: str | None = None,
    port_name: str = "",
) -> dict[str, Any]:
    """Run the full probe flow, persisting results incrementally after each stage."""
    commands = load_command_set(set_name, include_alt_ecu=include_alt_ecu)
    report: dict[str, Any] = {
        "schema_version": 1,
        "started_at": datetime.now(timezone.utc).isoformat(),
        "port": port_name,
        "set": set_name,
        "include_alt_ecu": include_alt_ecu,
        "tag": tag,
        "total_commands": len(commands),
        "adapter": None,
        "mode01_bitmaps": None,
        "vin": None,
        "commands": [],
        "summary": {},
        "completed_at": None,
    }

    def save() -> None:
        counts: dict[str, int] = {}
        for item in report["commands"]:
            outcome = item.get("outcome", "unknown")
            counts[outcome] = counts.get(outcome, 0) + 1
        report["summary"] = counts
        atomic_write_json(out_path, report)

    try:
        report["adapter"] = session.initialize(fast_stn_timeout=False)
        save()
        print(f"Adapter: {report['adapter'].get('ati')} | STN: {report['adapter'].get('sti')} | V: {report['adapter'].get('atrv')}")

        if set_name != "dcdc":
            report["mode01_bitmaps"] = session.probe_mode01_bitmaps()
            save()
            report["vin"] = session.probe_vin()
            save()
            print(f"VIN: {report['vin'].get('vin') or report['vin'].get('outcome')} | Mode01 ECUs: {list(report['mode01_bitmaps'].get('supported_by_ecu', {}).keys())}")

        for idx, cmd_spec in enumerate(commands, start=1):
            rec = session.probe_command(cmd_spec)
            report["commands"].append(rec)
            status = rec["outcome"]
            extra = ""
            if status == "data":
                vals = ", ".join(f"{k}={v['value']}{v['unit']}" for k, v in rec.get("decoded", {}).items())
                extra = f" -> {vals}" if vals else f" -> {rec.get('data_hex', '')}"
            elif status == "negative_response":
                extra = f" (NRC {rec.get('nrc_hex')})"
            elif status == "adapter_error":
                extra = f" ({rec.get('error')})"
            print(f"[{idx}/{len(commands)}] {rec['hdr']} {rec['request']} ({rec['flow_control']}): {status}{extra}")
            if idx % 10 == 0:
                save()

        report["completed_at"] = datetime.now(timezone.utc).isoformat()
    finally:
        save()

    return report


def _load_log_commands(include_dcdc: bool) -> list[dict[str, Any]]:
    fcm1_lookup, obdb_cmds = _load_obdb_data()
    profile_cmds = _load_profile_list(fcm1_lookup)
    by_key = {(c["hdr"], c["service"], c["pid"]): c for c in profile_cmds}
    obdb_by_key = {(c["hdr"], c["service"], c["pid"]): c for c in obdb_cmds if not c.get("eax")}

    selected: list[dict[str, Any]] = []
    for key in LOG_BASE_KEYS:
        if key in by_key:
            selected.append(by_key[key])
    if include_dcdc:
        for key in LOG_DCDC_KEYS:
            if key in obdb_by_key:
                selected.append(obdb_by_key[key])

    selected.sort(key=lambda c: (c["hdr"], c["service"], c["pid"]))
    return selected


def run_log(
    session: ElmSession,
    out_path: Path,
    include_dcdc: bool = False,
    duration_s: float | None = None,
    max_cycles: int | None = None,
    tag: str | None = None,
) -> dict[str, Any]:
    """Poll baseline & calibration signals continuously to CSV, auto-dropping commands after 3 failures."""
    print("SAFETY: Run --log stationary first. Only drive with a passenger operating the laptop.")
    adapter = session.initialize(fast_stn_timeout=True)
    print(f"Adapter: {adapter.get('ati')} | STN: {adapter.get('sti')} | V: {adapter.get('atrv')}")

    commands = _load_log_commands(include_dcdc=include_dcdc)
    failures: dict[tuple[str, str, str], int] = {}
    disabled: set[tuple[str, str, str]] = set()

    signal_cols: list[tuple[tuple[str, str, str], str, str]] = []
    for c in commands:
        ckey = (c["hdr"], c["service"], c["pid"])
        for sig in c["signals"]:
            col_name = f"{c['hdr']}_{c['service']}{c['pid']}_{sig['id']}"
            signal_cols.append((ckey, sig["id"], col_name))

    fieldnames = [
        "timestamp_iso",
        "elapsed_s",
        "req_per_sec",
        "tag",
        "hv_kw",
        *[col_name for _, _, col_name in signal_cols],
    ]

    out_path.parent.mkdir(parents=True, exist_ok=True)
    start_t = time.perf_counter()
    last_print_t = start_t
    total_requests = 0
    cycles = 0

    with open(out_path, "w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=fieldnames)
        writer.writeheader()
        fh.flush()

        try:
            while True:
                if max_cycles is not None and cycles >= max_cycles:
                    break
                now = time.perf_counter()
                if duration_s is not None and (now - start_t) >= duration_s:
                    break

                cycle_vals: dict[tuple[tuple[str, str, str], str], Any] = {}
                for c in commands:
                    ckey = (c["hdr"], c["service"], c["pid"])
                    if ckey in disabled:
                        continue
                    total_requests += 1
                    res = session._single_query(
                        c["hdr"], c["rax"], c["service"], c["pid"], signals=c["signals"]
                    )
                    if res["outcome"] == "data":
                        failures[ckey] = 0
                        for sig_id, decoded in res.get("decoded", {}).items():
                            cycle_vals[(ckey, sig_id)] = decoded["value"]
                    else:
                        cnt = failures.get(ckey, 0) + 1
                        failures[ckey] = cnt
                        if cnt >= 3:
                            disabled.add(ckey)
                            print(f"\nDropped {ckey[0]} {ckey[1]}{ckey[2]} after 3 consecutive failures ({res['outcome']}).")

                elapsed = time.perf_counter() - start_t
                rps = total_requests / elapsed if elapsed > 0 else 0.0
                hv_v = cycle_vals.get((("7E2", "01", "9A"), "HEV_BATT_V"))
                hv_a = cycle_vals.get((("7E2", "01", "9A"), "HEV_BATT_A"))
                hv_kw = round(hv_v * hv_a / 1000.0, 3) if (hv_v is not None and hv_a is not None) else ""

                row: dict[str, Any] = {
                    "timestamp_iso": datetime.now(timezone.utc).isoformat(),
                    "elapsed_s": round(elapsed, 3),
                    "req_per_sec": round(rps, 2),
                    "tag": tag or "",
                    "hv_kw": hv_kw,
                }
                for ckey, sig_id, col_name in signal_cols:
                    val = cycle_vals.get((ckey, sig_id))
                    row[col_name] = "" if val is None else val
                writer.writerow(row)
                fh.flush()
                cycles += 1

                if time.perf_counter() - last_print_t >= 1.0:
                    last_print_t = time.perf_counter()
                    rpm = cycle_vals.get((("7E0", "01", "0C"), "RPM"), "-")
                    spd = cycle_vals.get((("7E0", "01", "0D"), "VSS"), "-")
                    soc = cycle_vals.get((("7E2", "01", "5B"), "BAT_SOC"), "-")
                    aux = cycle_vals.get((("7E0", "01", "42"), "VPWR"), "-")
                    brk = cycle_vals.get((("7B0", "21", "07"), "COROLLAHYBRID_WHEEL_CYLINDER_PRESSURE"), "-")
                    print(
                        f"[{elapsed:6.1f}s] {rps:4.1f} req/s | RPM={rpm} | km/h={spd} | "
                        f"HV={hv_v if hv_v is not None else '-'}V {hv_a if hv_a is not None else '-'}A ({hv_kw if hv_kw != '' else '-'}kW) | "
                        f"SOC={soc}% | 12V={aux}V | Brk={brk}V | dropped={len(disabled)}"
                    )
        except KeyboardInterrupt:
            print("\nStopped by user.")

    return {
        "cycles": cycles,
        "total_requests": total_requests,
        "dropped": [f"{h}.{s}{p}" for (h, s, p) in sorted(disabled)],
        "out": str(out_path),
    }


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Read-only laptop OBD probe and calibration logger for HybridDash (OBDLink LX)."
    )
    parser.add_argument("--list-ports", action="store_true", help="List available serial/COM ports and exit.")
    parser.add_argument("--port", help="Serial COM port for the OBDLink LX (e.g. COM5).")
    parser.add_argument("--baudrate", type=int, default=115200, help="Serial baud rate (ignored by SPP, default 115200).")
    parser.add_argument(
        "--set",
        dest="command_set",
        choices=("profile", "all", "dcdc"),
        default="profile",
        help="Command set to probe: profile (default), all (all 3 OBDb files), or dcdc (12V/DC-DC candidates).",
    )
    parser.add_argument("--no-alt-ecu", action="store_true", help="Skip alternate UDS ECU probing (7D2<->7E2, 700<->7E0).")
    parser.add_argument("--out", help="Output JSON (or CSV in --log mode) path.")
    parser.add_argument("--tag", help="Optional scenario tag stored in output metadata / CSV.")
    parser.add_argument("--timeout", type=float, default=1.5, help="Command timeout in seconds (default 1.5).")
    parser.add_argument("--log", action="store_true", help="Run continuous CSV calibration logger instead of probe.")
    parser.add_argument("--duration", type=float, default=None, help="Optional duration limit in seconds for --log mode.")
    parser.add_argument("--include-dcdc", action="store_true", help="Include 7D2 DC-DC candidate PIDs in --log mode.")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)

    if args.list_ports:
        ports = list_serial_ports()
        if not ports:
            print("No serial ports found.")
        else:
            for p in ports:
                print(f"{p['device']}: {p['description']} [{p['hwid']}]")
        return 0

    if not args.port:
        parser.error("--port is required unless --list-ports is used")

    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    if args.out:
        out_path = Path(args.out)
    elif args.log:
        out_path = ROOT / "reference" / "captures" / f"log-{stamp}.csv"
    else:
        out_path = ROOT / "reference" / "captures" / f"probe-{args.command_set}-{stamp}.json"

    transport = SerialTransport(args.port, baudrate=args.baudrate)
    try:
        session = ElmSession(transport, timeout_s=args.timeout)
        if args.log:
            summary = run_log(
                session,
                out_path=out_path,
                include_dcdc=args.include_dcdc,
                duration_s=args.duration,
                tag=args.tag,
            )
            print(f"Log complete: {summary['cycles']} cycles saved to {out_path}")
        else:
            report = run_probe(
                session,
                set_name=args.command_set,
                out_path=out_path,
                include_alt_ecu=not args.no_alt_ecu,
                tag=args.tag,
                port_name=args.port,
            )
            print(f"Probe complete: {report['summary']} saved to {out_path}")
    finally:
        transport.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())

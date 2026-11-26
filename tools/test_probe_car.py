#!/usr/bin/env python3
"""Unit tests for tools/probe_car.py using a fake ELM327/STN transport (no serial hardware needed)."""
from __future__ import annotations

import csv
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import probe_car as pc  # noqa: E402


class FakeElmTransport:
    """Scripted ELM327/STN adapter emulator recording every outgoing command."""

    def __init__(self, handler=None) -> None:
        self.sent: list[str] = []
        self.handler = handler
        self.hdr = "7DF"
        self.rax: str | None = None
        self.eax: str | None = None
        self.protocol = "6"
        self.fc_explicit = False
        self.closed = False

    def exchange(self, command: str, timeout_s: float = 1.5) -> str:
        self.sent.append(command)
        if command == "ATZ":
            return "ELM327 v1.4b\r\r>"
        if command == "ATI":
            return "ELM327 v1.4b\r\r>"
        if command == "STI":
            return "STN2255 v5.6.5\r\r>"
        if command == "STDI":
            return "OBDLink LX r1.0\r\r>"
        if command == "ATRV":
            return "12.4V\r\r>"
        if command == "ATDPN":
            return f"A{self.protocol}\r\r>"
        if command in ("ATE0", "ATL0", "ATS0", "ATH1", "ATCAF1", "ATAT1") or command.startswith("ATST"):
            return "OK\r\r>"
        if command.startswith("ATSP"):
            self.protocol = command[4:]
            return "OK\r\r>"
        if command.startswith("ATSH"):
            self.hdr = command[4:]
            return "OK\r\r>"
        if command.startswith("ATCRA"):
            self.rax = command[5:] or None
            return "OK\r\r>"
        if command.startswith("ATCEA"):
            self.eax = command[5:] or None
            return "OK\r\r>"
        if command.startswith("ATFCSH") or command == "ATFCSD300000":
            return "OK\r\r>"
        if command == "ATFCSM1":
            self.fc_explicit = True
            return "OK\r\r>"
        if command == "ATFCSM0":
            self.fc_explicit = False
            return "OK\r\r>"

        if self.handler is not None:
            return self.handler(self, command)
        return "NO DATA\r\r>"

    def close(self) -> None:
        self.closed = True


class SafetyTests(unittest.TestCase):
    def test_accepts_read_only_services_and_allowed_at(self) -> None:
        for svc, pid in (("01", "0C"), ("09", "02"), ("21", "07"), ("22", "10A1")):
            pc.require_read_only(svc, pid)
            self.assertEqual(pc.validate_outgoing_command(svc + pid), svc + pid)
        for at in ("ATZ", "ATSP6", "ATSP0", "ATSH7D2", "ATCRA7DA", "ATCRA", "ATFCSM1", "ATCEA2A", "ATCEA"):
            self.assertEqual(pc.validate_outgoing_command(at), at)

    def test_rejects_write_session_or_unknown_commands(self) -> None:
        for bad in ("04", "1001", "1101", "2701", "2E1234", "2F123403", "31010203", "3E00", "ATSP5", "STPX H:7D2", "01GG"):
            with self.assertRaises(ValueError, msg=f"Should block {bad}"):
                pc.validate_outgoing_command(bad)


class ParserAndCodecTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        profile = json.loads(pc.PROFILE_PATH.read_text(encoding="utf-8"))
        cls.by_key = {}
        for cmd in profile["commands"]:
            svc, pid = next(iter(cmd["cmd"].items()))
            cls.by_key[f"{cmd['hdr']}.{svc}{pid}"] = cmd

    def _decode(self, key: str, raw_text: str, role: str) -> float:
        cmd = self.by_key[key]
        parsed = pc.parse_elm_response(raw_text)
        self.assertIsInstance(parsed, pc.ParsedFrames)
        assert isinstance(parsed, pc.ParsedFrames)
        payload = parsed.payloads[cmd["rax"]]
        pid = next(iter(cmd["cmd"].values()))
        data = payload[1 + len(pid) // 2 :]
        sig = next(s for s in cmd["signals"] if s.get("role") == role)
        decoded = pc.decode_signal(sig["fmt"], data)
        self.assertIsNotNone(decoded)
        assert decoded is not None
        return float(decoded["value"])

    def test_mode01_captures_from_obdb_2022(self) -> None:
        self.assertAlmostEqual(957.0, self._decode("7E0.010C", "7E804410C0EF4\r\r>", "ICE_RPM"), places=3)
        self.assertAlmostEqual(1.88, self._decode("7E0.019D", "7E806419D005E005E", "FUEL_RATE_GS"), places=3)
        self.assertAlmostEqual(20.0, self._decode("7E0.0162", "7E803416291", "ICE_TORQUE_PCT"), places=3)
        self.assertAlmostEqual(147.0, self._decode("7E0.0163", "7E80441630093", "ICE_TORQUE_REF_NM"), places=3)

    def test_picks_addressed_ecu_when_multiple_answer(self) -> None:
        response = "7E804410C0EF4\r7EB04410C3E00\r7EE04410C1700"
        self.assertAlmostEqual(957.0, self._decode("7E0.010C", response, "ICE_RPM"), places=3)

    def test_multiframe_uds_reassembly_and_decoding(self) -> None:
        hv = "7DA1009621F9A0E002C\r7DA21C0049000000000"
        self.assertAlmostEqual(179.0, self._decode("7D2.221F9A", hv, "HV_VOLTAGE"), places=2)
        self.assertAlmostEqual(116.8, self._decode("7D2.221F9A", hv, "HV_CURRENT"), places=3)

        charging = "7DA1009621F9A0E0032\r7DA2180FF4C00000000"
        self.assertAlmostEqual(-18.0, self._decode("7D2.221F9A", charging, "HV_CURRENT"), places=3)

        mg2 = "7DA100C6210A187D77E\r7DA213102007E370400"
        self.assertAlmostEqual(2007.0, self._decode("7D2.2210A1", mg2, "MG2_RPM"), places=3)
        self.assertAlmostEqual(-57.125, self._decode("7D2.2210A1", mg2, "MG2_TORQUE_NM"), places=3)

        self.assertAlmostEqual(79.60784, self._decode("7D2.221F5B", "7DA04621F5BCB", "HV_SOC"), places=4)

    def test_errors_pending_and_negative_responses(self) -> None:
        self.assertIsInstance(pc.parse_elm_response("NO DATA\r\r>"), pc.ParsedNoData)
        self.assertIsInstance(pc.parse_elm_response("SEARCHING...\r>"), pc.ParsedNoData)
        self.assertIsInstance(pc.parse_elm_response("CAN ERROR\r>"), pc.ParsedError)
        self.assertIsInstance(pc.parse_elm_response("?\r>"), pc.ParsedError)
        self.assertIsInstance(pc.parse_elm_response("7DA1009621F9A0E002C"), pc.ParsedError)

        pending = pc.parse_elm_response("7DA037F2278\r7DA04621F5BCB")
        self.assertIsInstance(pending, pc.ParsedFrames)
        assert isinstance(pending, pc.ParsedFrames)
        self.assertEqual(0x62, pending.payloads["7DA"][0])

        negative = pc.parse_elm_response("7DA037F2231")
        self.assertIsInstance(negative, pc.ParsedFrames)
        assert isinstance(negative, pc.ParsedFrames)
        self.assertEqual(0x7F, negative.payloads["7DA"][0])

    def test_codec_null_markers_short_data_and_map(self) -> None:
        self.assertIsNone(pc.decode_signal({"bix": 16, "len": 16}, b"\x01\x02\x03"))
        self.assertIsNone(pc.decode_signal({"len": 8, "nullmax": 255}, b"\xFF"))
        self.assertIsNone(pc.decode_signal({"len": 8, "nullmin": 0}, b"\x00"))
        mapped = pc.decode_signal(
            {"len": 8, "map": {"2": {"description": "Miles", "value": "MI"}}},
            b"\x02",
        )
        self.assertEqual(mapped, {"value": 2.0, "raw": 2, "unit": "", "label": "MI"})


class SessionProtocolTests(unittest.TestCase):
    def test_init_and_atsp6_to_atsp0_fallback(self) -> None:
        attempts = {"0100": 0}

        def handler(tr: FakeElmTransport, cmd: str) -> str:
            if cmd == "0100":
                attempts["0100"] += 1
                if attempts["0100"] == 1:
                    return "UNABLE TO CONNECT\r\r>"
                return "7E8064100BE3EA813\r7EA06410080000001\r\r>"
            if cmd == "0120":
                return "7EA06412000000000\r\r>"
            return "NO DATA\r\r>"

        tr = FakeElmTransport(handler)
        session = pc.ElmSession(tr)
        info = session.initialize()
        self.assertTrue(info["is_stn"])
        self.assertEqual(info["stdi"], "OBDLINK LX R1.0")
        self.assertEqual(info["warnings"], [])

        bm = session.probe_mode01_bitmaps()
        self.assertEqual(bm["protocol_fallback"], "ATSP0")
        self.assertEqual(bm["protocol_after_fallback"], "A0")
        self.assertIn("0C", bm["supported_by_ecu"]["7E8"])
        self.assertIn("20", bm["supported_by_ecu"]["7EA"])

    def test_negative_response_not_retried_and_adapter_error_retried_once(self) -> None:
        err_calls = {"2210A1": 0, "221F5B": 0}

        def handler(tr: FakeElmTransport, cmd: str) -> str:
            if cmd == "221F5B":
                err_calls["221F5B"] += 1
                return "7DA037F2231\r\r>"
            if cmd == "2210A1":
                err_calls["2210A1"] += 1
                if err_calls["2210A1"] == 1:
                    return "CAN ERROR\r\r>"
                return "7DA100C6210A187D77E\r7DA213102007E370400\r\r>"
            return "NO DATA\r\r>"

        tr = FakeElmTransport(handler)
        session = pc.ElmSession(tr)
        session.initialize()

        neg = session.probe_command(
            {"hdr": "7D2", "rax": "7DA", "service": "22", "pid": "1F5B", "signals": []}
        )
        self.assertEqual(neg["outcome"], "negative_response")
        self.assertEqual(neg["nrc"], 0x31)
        self.assertEqual(err_calls["221F5B"], 1)

        ok = session.probe_command(
            {
                "hdr": "7D2",
                "rax": "7DA",
                "service": "22",
                "pid": "10A1",
                "signals": [{"id": "MG2", "fmt": {"len": 16, "add": -32768, "unit": "rpm"}}],
            }
        )
        self.assertEqual(ok["outcome"], "data")
        self.assertEqual(err_calls["2210A1"], 2)
        self.assertAlmostEqual(ok["decoded"]["MG2"]["value"], 2007.0)

    def test_explicit_flow_control_rescue_and_reset(self) -> None:
        def handler(tr: FakeElmTransport, cmd: str) -> str:
            if cmd == "221022":
                if not tr.fc_explicit:
                    return "7C8100A621022010203\r\r>"  # truncated without FC
                return "7C810086210220A280000\r7C82100000000000000\r\r>"
            if cmd == "010C":
                return "7E804410C0EF4\r\r>"
            return "NO DATA\r\r>"

        tr = FakeElmTransport(handler)
        session = pc.ElmSession(tr)
        session.initialize()

        rescued = session.probe_command(
            {
                "hdr": "7C0",
                "rax": "7C8",
                "service": "22",
                "pid": "1022",
                "fcm1": True,
                "signals": [{"id": "FLV", "fmt": {"len": 16, "div": 100, "unit": "liters"}}],
            }
        )
        self.assertEqual(rescued["outcome"], "data")
        self.assertEqual(rescued["flow_control"], "explicit_rescue")
        self.assertAlmostEqual(rescued["decoded"]["FLV"]["value"], 26.0)
        self.assertIn("ATFCSM1", tr.sent)

        # Next command must restore automatic flow control (ATFCSM0)
        session.probe_command({"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "0C", "signals": []})
        self.assertIn("ATFCSM0", tr.sent)
        self.assertFalse(tr.fc_explicit)

    def test_extended_addressing_and_vin(self) -> None:
        def handler(tr: FakeElmTransport, cmd: str) -> str:
            if cmd == "2115":
                self.assertEqual(tr.eax, "2A")
                return "7582A0461152A00\r\r>"
            if cmd == "0902":
                # 49 02 01 + 17 ASCII chars = 20 bytes
                vin_hex = "490201" + b"SB1Z93BE10E123456".hex().upper()
                return (
                    f"7E81014{vin_hex[:6]}\r"
                    f"7E821{vin_hex[6:20]}\r"
                    f"7E822{vin_hex[20:]}\r\r>"
                )
            if cmd == "010C":
                self.assertIsNone(tr.eax)
                return "7E804410C0EF4\r\r>"
            return "NO DATA\r\r>"

        tr = FakeElmTransport(handler)
        session = pc.ElmSession(tr)
        session.initialize()

        vin_res = session.probe_vin()
        self.assertEqual(vin_res["outcome"], "data")
        self.assertEqual(vin_res["vin"], "SB1Z93BE10E123456")

        ext_res = session.probe_command(
            {"hdr": "750", "rax": "758", "eax": "2A", "service": "21", "pid": "15", "signals": []}
        )
        self.assertEqual(ext_res["outcome"], "data")
        self.assertEqual(ext_res["data_hex"], "2A00")

        session.probe_command({"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "0C", "signals": []})
        self.assertIn("ATCEA", tr.sent)


class CommandSetsAndRunnersTests(unittest.TestCase):
    def test_dcdc_and_all_command_sets_load_from_obdb(self) -> None:
        dcdc = pc.load_command_set("dcdc", include_alt_ecu=True)
        dcdc_7d2_pids = {c["pid"] for c in dcdc if c["hdr"] == "7D2"}
        self.assertEqual(dcdc_7d2_pids, set(pc.DCDC_TARGET_PIDS))
        self.assertTrue(any(c["hdr"] == "7E2" and c["pid"] == "111C" and c.get("alternate_for") == "7D2" for c in dcdc))

        all_cmds = pc.load_command_set("all", include_alt_ecu=True)
        keys = [(c["hdr"], c.get("eax") or "", c["service"], c["pid"]) for c in all_cmds]
        self.assertEqual(len(keys), len(set(keys)), "Duplicate commands in --set all")
        self.assertGreater(len(all_cmds), 250)

    def test_run_probe_writes_json_and_run_log_writes_csv_and_drops_dead_pids(self) -> None:
        def handler(tr: FakeElmTransport, cmd: str) -> str:
            if cmd == "0100":
                return "7E8064100BE3EA813\r\r>"
            if cmd == "010C":
                return "7E804410C0EF4\r\r>"
            if cmd == "0142":
                return "7E804414237DC\r\r>"  # 14.300 V
            if cmd == "019A":
                return "7EA1008419A00002B80\r7EA2100C80000000000\r\r>"  # 174.0 V, 20.0 A
            if cmd == "22111C":
                return "7DA0462111C20\r\r>"  # 25.0 A
            if cmd == "22111D":
                return "7DA0462111D90\r\r>"  # ~11.25 V
            return "NO DATA\r\r>"

        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            probe_out = tmp / "probe.json"
            tr_probe = FakeElmTransport(handler)
            report = pc.run_probe(
                pc.ElmSession(tr_probe),
                set_name="dcdc",
                out_path=probe_out,
                include_alt_ecu=False,
                tag="test-tag",
                port_name="FAKE",
            )
            self.assertTrue(probe_out.exists())
            loaded = json.loads(probe_out.read_text(encoding="utf-8"))
            self.assertEqual(loaded["tag"], "test-tag")
            self.assertEqual(loaded["summary"]["data"], 3)
            self.assertEqual(report["summary"]["no_data"], 5)

            csv_out = tmp / "log.csv"
            tr_log = FakeElmTransport(handler)
            log_summary = pc.run_log(
                pc.ElmSession(tr_log),
                out_path=csv_out,
                include_dcdc=True,
                max_cycles=5,
                tag="stationary",
            )
            self.assertEqual(log_summary["cycles"], 5)
            self.assertIn("7D2.2215F7", log_summary["dropped"])
            with open(csv_out, newline="", encoding="utf-8") as fh:
                rows = list(csv.DictReader(fh))
            self.assertEqual(len(rows), 5)
            self.assertEqual(rows[0]["tag"], "stationary")
            self.assertAlmostEqual(float(rows[0]["7E0_010C_RPM"]), 957.0)
            self.assertAlmostEqual(float(rows[0]["hv_kw"]), 3.48, places=2)


if __name__ == "__main__":
    unittest.main()

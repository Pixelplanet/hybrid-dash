#!/usr/bin/env python3
"""Unit tests for tools/probe_car.py and tools/analyze_captures.py (no serial hardware needed)."""
from __future__ import annotations

import csv
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import analyze_captures as ac  # noqa: E402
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
        if command.startswith("ATTA"):
            return "OK\r\r>"
        if command.startswith("ATFCSH") or (command.startswith("ATFCSD") and command.endswith("300000")):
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
        for at in ("ATZ", "ATSP6", "ATSP0", "ATSH7D2", "ATCRA7DA", "ATCRA", "ATFCSM1", "ATFCSD300000", "ATFCSD2A300000", "ATCEA2A", "ATCEA", "ATTA2A"):
            self.assertEqual(pc.validate_outgoing_command(at), at)

    def test_rejects_write_session_or_unknown_commands(self) -> None:
        for bad in ("04", "1001", "1101", "2701", "2E1234", "2F123403", "31010203", "3E00", "ATSP5", "STPX H:7D2", "01GG"):
            with self.assertRaises(ValueError, msg=f"Should block {bad}"):
                pc.validate_outgoing_command(bad)

    def test_serial_port_bluetooth_hints(self) -> None:
        self.assertEqual(
            pc.classify_serial_port_hint(
                "Standard Serial over Bluetooth link (COM5)",
                "BTHENUM\\{00001101-0000-1000-8000-00805F9B34FB}_LOCALMFG&0002\\7&1234&0&00043E521234_C00000000",
            ),
            "Bluetooth SPP (likely Outgoing)",
        )
        self.assertEqual(
            pc.classify_serial_port_hint(
                "Standard Serial over Bluetooth link (COM6)",
                "BTHENUM\\{00001101-0000-1000-8000-00805F9B34FB}_LOCALMFG&0000\\7&1234&0&00000000_000000000",
            ),
            "Bluetooth SPP (likely Incoming)",
        )
        self.assertEqual(pc.classify_serial_port_hint("USB Serial Port", "USB\\VID_0403&PID_6001"), "")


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
        self.assertAlmostEqual(957.0, self._decode("7DF.010C", "7E804410C0EF4\r\r>", "ICE_RPM"), places=3)
        self.assertAlmostEqual(1.88, self._decode("7DF.019D", "7E806419D005E005E", "FUEL_RATE_GS"), places=3)
        self.assertAlmostEqual(20.0, self._decode("7DF.0162", "7E803416291", "ICE_TORQUE_PCT"), places=3)
        self.assertAlmostEqual(147.0, self._decode("7DF.0163", "7E80441630093", "ICE_TORQUE_REF_NM"), places=3)

    def test_picks_addressed_ecu_when_multiple_answer(self) -> None:
        response = "7E804410C0EF4\r7EB04410C3E00\r7EE04410C1700"
        self.assertAlmostEqual(957.0, self._decode("7DF.010C", response, "ICE_RPM"), places=3)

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

    def test_configure_target_exception_and_single_query_atsp0_fallback(self) -> None:
        class FlakyInitTransport(FakeElmTransport):
            def __init__(self) -> None:
                super().__init__()
                self.atz_calls = 0
                self.fail_atsh = False

            def exchange(self, command: str, timeout_s: float = 1.5) -> str:
                if command == "ATZ":
                    self.atz_calls += 1
                    if self.atz_calls == 1:
                        raise TimeoutError("BT wake timeout")
                if command.startswith("ATSH") and self.fail_atsh:
                    raise TimeoutError("ATSH timeout")
                if command == "0142":
                    if self.protocol == "6":
                        return "UNABLE TO CONNECT\r\r>"
                    return "7E804414237DC\r\r>"
                return super().exchange(command, timeout_s)

        tr = FlakyInitTransport()
        session = pc.ElmSession(tr)
        session.initialize()
        self.assertEqual(tr.atz_calls, 2)

        tr.fail_atsh = True
        ok, err = session.configure_target("7E0", "7E8")
        self.assertFalse(ok)
        self.assertIn("TimeoutError", err or "")
        tr.fail_atsh = False

        res = session.probe_command(
            {"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "42", "signals": [{"id": "VPWR", "fmt": {"len": 16, "div": 1000, "unit": "volts"}}]}
        )
        self.assertEqual(res["outcome"], "data")
        self.assertEqual(session.protocol_fallback, "ATSP0")
        self.assertAlmostEqual(res["decoded"]["VPWR"]["value"], 14.3, places=2)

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

    def test_tpms_extended_flow_control_and_command_set(self) -> None:
        tpms_cmds = pc.load_command_set("tpms", include_alt_ecu=False)
        self.assertTrue(any(c["hdr"] == "750" and c.get("eax") == "2A" and c["service"] == "21" and c["pid"] == "10" for c in tpms_cmds))

        def handler(tr: FakeElmTransport, cmd: str) -> str:
            if cmd == "2110" and tr.eax == "2A":
                if not tr.fc_explicit:
                    return "NO DATA\r\r>"
                return "7582A1008611020212223\r7582A2124250000000000\r\r>"
            return "NO DATA\r\r>"

        tr = FakeElmTransport(handler)
        session = pc.ElmSession(tr)
        session.initialize()
        res = session.probe_command(
            {"hdr": "750", "rax": "758", "eax": "2A", "service": "21", "pid": "10", "fcm1": True, "signals": []}
        )
        self.assertEqual(res["outcome"], "data")
        self.assertEqual(res["flow_control"], "explicit_rescue")
        self.assertIn("ATTA2A", tr.sent)
        self.assertIn("ATFCSD2A300000", tr.sent)

    def test_query_spec_parsing_safety_and_execution(self) -> None:
        with self.assertRaises(ValueError):
            pc.parse_query_spec("7E0:7E8:2E1234")  # write service blocked
        with self.assertRaises(ValueError):
            pc.parse_query_spec("7E0:7E8")

        spec = pc.parse_query_spec("7D2:7DA:22111C")
        self.assertEqual(spec["service"], "22")
        self.assertEqual(spec["pid"], "111C")
        self.assertTrue(len(spec["signals"]) >= 1)

        def handler(tr: FakeElmTransport, cmd: str) -> str:
            if cmd == "22111C":
                return "7DA0462111C20\r\r>"
            return "NO DATA\r\r>"

        with tempfile.TemporaryDirectory() as tmpdir:
            out_json = Path(tmpdir) / "query.json"
            tr = FakeElmTransport(handler)
            report = pc.run_queries(pc.ElmSession(tr), ["7D2:7DA:22111C"], out_path=out_json, tag="parked")
            self.assertEqual(report["commands"][0]["outcome"], "data")
            self.assertAlmostEqual(report["commands"][0]["decoded"]["COROLLAHYBRID_DC_DC_CONV_OUTPUT"]["value"], 25.0)
            self.assertTrue(out_json.exists())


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

    def test_load_log_commands_from_probes(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            probe_a = tmp / "probe-a.json"
            probe_b = tmp / "probe-b.json"
            probe_a.write_text(
                json.dumps(
                    {
                        "commands": [
                            {"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "0C", "tier": "fast", "outcome": "data"},
                            {"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "42", "tier": "slow", "outcome": "data"},
                            {"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "63", "tier": "slow", "outcome": "data"},
                            {"hdr": "7C0", "rax": "7C8", "service": "22", "pid": "1022", "tier": "slow", "flow_control": "explicit_rescue", "outcome": "data"},
                            {"hdr": "7D2", "rax": "7DA", "service": "22", "pid": "1069", "tier": "fast", "outcome": "no_data"},
                            {"hdr": "7E2", "rax": "7EA", "service": "22", "pid": "1069", "tier": "fast", "alternate_for": "7D2", "outcome": "data"},
                            {"hdr": "747", "rax": "74F", "service": "22", "pid": "182E", "tier": "ondemand", "outcome": "data"},
                        ]
                    }
                ),
                encoding="utf-8",
            )
            probe_b.write_text(
                json.dumps(
                    {
                        "commands": [
                            {"hdr": "7D2", "rax": "7DA", "service": "22", "pid": "111C", "outcome": "data"},
                            {"hdr": "7D2", "rax": "7DA", "service": "22", "pid": "111D", "outcome": "no_data"},
                        ]
                    }
                ),
                encoding="utf-8",
            )

            cmds = pc.load_log_commands_from_probes([probe_a, probe_b], include_ondemand=False)
            by_key = {(c["hdr"], c["service"], c["pid"]): c for c in cmds}
            self.assertIn(("7E0", "01", "0C"), by_key)
            self.assertEqual(by_key[("7E0", "01", "42")]["tier"], "medium")
            self.assertEqual(by_key[("7E0", "01", "63")]["tier"], "slow")
            self.assertTrue(by_key[("7C0", "22", "1022")]["explicit_fc"])
            self.assertIn(("7E2", "22", "1069"), by_key)
            self.assertNotIn(("7D2", "22", "1069"), by_key)
            self.assertIn(("7D2", "22", "111C"), by_key)
            self.assertEqual(by_key[("7D2", "22", "111C")]["tier"], "medium")
            self.assertNotIn(("7D2", "22", "111D"), by_key)
            self.assertNotIn(("747", "22", "182E"), by_key)

            cmds_od = pc.load_log_commands_from_probes([probe_a], include_ondemand=True)
            self.assertTrue(any((c["hdr"], c["pid"]) == ("747", "182E") for c in cmds_od))

    def test_run_probe_and_tiered_run_log_with_derived_metrics_and_meta(self) -> None:
        polled_counts: dict[str, int] = {}

        def handler(tr: FakeElmTransport, cmd: str) -> str:
            polled_counts[cmd] = polled_counts.get(cmd, 0) + 1
            if cmd == "0100":
                return "7E8064100BE3EA813\r\r>"
            if cmd == "010C":
                return "7E804410C0EF4\r\r>"  # 957.0 rpm
            if cmd == "0162":
                return "7E803416291\r\r>"  # 20%
            if cmd == "0163":
                return "7E80441630093\r\r>"  # 147 Nm -> 29.4 Nm -> ~2.946 kW
            if cmd == "019D":
                return "7E806419D005E005E\r\r>"  # 1.88 g/s
            if cmd == "0142":
                return "7E804414237DC\r\r>"  # 14.300 V
            if cmd == "019A":
                return "7EA1008419A00002B80\r7EA2100C80000000000\r\r>"  # 174.0 V, 20.0 A -> 3.48 kW
            if cmd == "22111C":
                return "7DA0462111C20\r\r>"  # 25.0 A
            if cmd == "22111D":
                return "7DA0462111DB8\r\r>"  # ~14.37408 V -> ~0.359 kW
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

            polled_counts.clear()
            csv_out = tmp / "log.csv"
            tr_log = FakeElmTransport(handler)
            log_summary = pc.run_log(
                pc.ElmSession(tr_log),
                out_path=csv_out,
                include_dcdc=True,
                max_cycles=11,
                tag="stationary",
                port_name="FAKE",
            )
            self.assertEqual(log_summary["cycles"], 11)
            self.assertIn("7D2.2215F7", log_summary["dropped"])
            # Tier cadence check: fast=11, medium (0,5,10)=3, slow (0)=1
            self.assertEqual(polled_counts["010C"], 11)
            self.assertEqual(polled_counts["0142"], 3)
            self.assertEqual(polled_counts["0163"], 1)

            with open(csv_out, newline="", encoding="utf-8") as fh:
                rows = list(csv.DictReader(fh))
            self.assertEqual(len(rows), 11)
            self.assertEqual(rows[0]["tag"], "stationary")
            self.assertAlmostEqual(float(rows[0]["7DF_010C_RPM"]), 957.0)
            self.assertAlmostEqual(float(rows[0]["hv_kw"]), 3.48, places=2)
            self.assertAlmostEqual(float(rows[0]["ice_kw"]), 2.946, places=2)
            self.assertGreater(float(rows[0]["bsfc_gkwh"]), 2000.0)
            self.assertGreater(float(rows[0]["dcdc_kw"]), 0.3)
            # Slow PID column only populated on cycle 0 (not cycle 1)
            self.assertEqual(rows[1]["7DF_0163_TQ_REF"], "")

            meta = json.loads(csv_out.with_suffix(".meta.json").read_text(encoding="utf-8"))
            self.assertEqual(meta["cycles"], 11)
            self.assertEqual(meta["reconnects"], 0)
            self.assertIn("7D2.2215F7", meta["dropped"])

    def test_run_log_auto_reconnects_on_transient_timeouts_without_dropping_valid_pids(self) -> None:
        state = {"conn": 0, "calls_on_conn0": 0}

        def make_transport() -> FakeElmTransport:
            conn_idx = state["conn"]
            state["conn"] += 1

            class DropTransport(FakeElmTransport):
                def exchange(self, command: str, timeout_s: float = 1.5) -> str:
                    if conn_idx == 0 and not command.startswith("AT") and command not in ("STI", "STDI", "ATDPN"):
                        state["calls_on_conn0"] += 1
                        if state["calls_on_conn0"] >= 2:
                            raise TimeoutError("Bluetooth link dropped")
                    if command == "010C":
                        return "7E804410C0EF4\r\r>"
                    if command == "010D":
                        return "7E803410D32\r\r>"
                    return super().exchange(command, timeout_s)

            return DropTransport()

        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            probe_json = tmp / "probe.json"
            probe_json.write_text(
                json.dumps(
                    {
                        "commands": [
                            {"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "0C", "tier": "fast", "outcome": "data"},
                            {"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "0D", "tier": "fast", "outcome": "data"},
                        ]
                    }
                ),
                encoding="utf-8",
            )
            csv_out = tmp / "drive.csv"
            tr0 = make_transport()
            orig_sleep = pc.time.sleep
            pc.time.sleep = lambda _s: None
            try:
                summary = pc.run_log(
                    pc.ElmSession(tr0),
                    out_path=csv_out,
                    from_probe=[probe_json],
                    max_cycles=3,
                    reconnect_fn=make_transport,
                    tag="reconnect-test",
                )
            finally:
                pc.time.sleep = orig_sleep

            self.assertEqual(summary["reconnects"], 1)
            self.assertEqual(summary["dropped"], [])
            with open(csv_out, newline="", encoding="utf-8") as fh:
                rows = list(csv.DictReader(fh))
            self.assertEqual(len(rows), 3)
            self.assertAlmostEqual(float(rows[2]["7E0_010C_RPM"]), 957.0)
            self.assertAlmostEqual(float(rows[2]["7E0_010D_VSS"]), 50.0)

    def test_load_all_answered_and_save_raw_jsonl(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            probe_json = tmp / "probe-all.json"
            probe_json.write_text(
                json.dumps(
                    {
                        "mode01_bitmaps": {"supported_by_ecu": {"7E8": ["0C", "11"], "7EA": ["0C", "A6"]}},
                        "commands": [
                            {"hdr": "7DF", "rax": "7E8", "service": "01", "pid": "0C", "tier": "fast", "outcome": "data"},
                            {"hdr": "7C4", "rax": "7CC", "service": "21", "pid": "3C", "outcome": "data"},
                        ],
                    }
                ),
                encoding="utf-8",
            )
            cmds = pc.load_log_commands_from_probes([probe_json], include_all_answered=True)
            by_key = {(c["hdr"], c["service"], c["pid"]): c for c in cmds}
            self.assertIn(("7C4", "21", "3C"), by_key)
            self.assertEqual(by_key[("7C4", "21", "3C")]["tier"], "slow")
            self.assertIn(("7DF", "01", "11"), by_key)
            self.assertIn(("7DF", "01", "A6"), by_key)

            def handler(tr: FakeElmTransport, cmd: str) -> str:
                if cmd == "010C":
                    return "7E804410C0EF4\r\r>"
                if cmd == "0111":
                    return "7E803411140\r\r>"
                if cmd == "01A6":
                    return "7EA0641A600001234\r\r>"
                if cmd == "213C":
                    return "7CC03613C0F\r\r>"
                return "NO DATA\r\r>"

            csv_out = tmp / "full.csv"
            summary = pc.run_log(
                pc.ElmSession(FakeElmTransport(handler)),
                out_path=csv_out,
                from_probe=[probe_json],
                include_all_answered=True,
                save_raw=True,
                max_cycles=1,
            )
            raw_path = Path(summary["raw_jsonl"])
            self.assertTrue(raw_path.exists())
            raw_lines = [json.loads(line) for line in raw_path.read_text(encoding="utf-8").splitlines() if line.strip()]
            self.assertEqual(len(raw_lines), 1)
            self.assertEqual(raw_lines[0]["d"]["7C4.213C"], "0F")
            self.assertEqual(raw_lines[0]["d"]["7DF.01A6"], "00001234")


class AnalyzerTests(unittest.TestCase):
    def test_analyze_probe_and_csv(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp = Path(tmpdir)
            probe1 = tmp / "probe-dcdc-off.json"
            probe2 = tmp / "probe-all.json"
            probe1.write_text(
                json.dumps(
                    {
                        "tag": "ready-loads-off",
                        "set": "dcdc",
                        "adapter": {"ati": "ELM327 v1.4b", "sti": "STN2255", "stdi": "OBDLink LX", "atrv": "14.2V", "atdpn": "6"},
                        "summary": {"data": 2},
                        "commands": [
                            {"hdr": "7E0", "rax": "7E8", "service": "01", "pid": "42", "outcome": "data", "decoded": {"VPWR": {"value": 14.3, "raw": 14300, "unit": "volts"}}},
                            {"hdr": "7D2", "rax": "7DA", "service": "22", "pid": "111C", "outcome": "data", "decoded": {"COROLLAHYBRID_DC_DC_CONV_OUTPUT": {"value": 18.75, "raw": 24, "unit": "amps"}}},
                        ],
                    }
                ),
                encoding="utf-8",
            )
            probe2.write_text(
                json.dumps(
                    {
                        "tag": "ready-all",
                        "set": "all",
                        "adapter": {"ati": "ELM327 v1.4b", "sti": "STN2255", "stdi": "OBDLink LX", "atrv": "14.1V", "atdpn": "6"},
                        "mode01_bitmaps": {"supported_by_ecu": {"7E8": ["0C", "0D"], "7EA": ["9A", "5B"]}},
                        "vin": {"outcome": "data", "vin": "SB1Z93BE10E123456"},
                        "summary": {"data": 3},
                        "commands": [
                            {"hdr": "7C0", "rax": "7C8", "service": "22", "pid": "1022", "flow_control": "explicit_rescue", "outcome": "data", "decoded": {"COROLLAHYBRID_FLV": {"value": 26.0, "raw": 2600, "unit": "liters"}}},
                            {"hdr": "747", "rax": "74F", "service": "22", "pid": "182E", "outcome": "data", "data_hex": "0EC00EC10EC2"},
                        ],
                    }
                ),
                encoding="utf-8",
            )

            probe_report = ac.analyze_probe_files([probe1, probe2])
            self.assertIn("SB1Z93BE10E123456", probe_report)
            self.assertIn("NiMH 747 22182E: 6 bytes (3 x 16-bit words)", probe_report)
            self.assertIn("DC-DC Multi-Capture Comparison", probe_report)
            self.assertIn("Explicit FC rescues: 7C0 221022", probe_report)

            csv_path = tmp / "drive.csv"
            with open(csv_path, "w", newline="", encoding="utf-8") as fh:
                fieldnames = [
                    "timestamp_iso", "elapsed_s", "req_per_sec", "tag", "hv_kw", "ice_kw", "bsfc_gkwh", "dcdc_kw",
                    "7E0_010D_VSS", "7E0_010C_RPM", "7E2_0149_APP_D", "7E2_019A_HEV_BATT_A",
                    "7B0_211F_COROLLAHYBRID_STOP_LIGHT_SW", "7B0_2107_COROLLAHYBRID_WHEEL_CYLINDER_PRESSURE",
                    "7B0_2148_COROLLAHYBRID_FR_REGEN_OPERATION", "7D2_221069_COROLLAHYBRID_MOTOR_REGENERATIVE_BREAK",
                    "7E0_0105_ECT", "7E0_0142_VPWR",
                ]
                writer = csv.DictWriter(fh, fieldnames=fieldnames)
                writer.writeheader()
                writer.writerow({
                    "timestamp_iso": "t0", "elapsed_s": "0.1", "req_per_sec": "18.0", "tag": "drive",
                    "hv_kw": "5.0", "ice_kw": "12.0", "bsfc_gkwh": "230.0", "dcdc_kw": "",
                    "7E0_010D_VSS": "40", "7E0_010C_RPM": "1800", "7E2_0149_APP_D": "35", "7E2_019A_HEV_BATT_A": "25.0",
                    "7B0_211F_COROLLAHYBRID_STOP_LIGHT_SW": "0", "7B0_2107_COROLLAHYBRID_WHEEL_CYLINDER_PRESSURE": "0.35",
                    "7B0_2148_COROLLAHYBRID_FR_REGEN_OPERATION": "0", "7D2_221069_COROLLAHYBRID_MOTOR_REGENERATIVE_BREAK": "0",
                    "7E0_0105_ECT": "35", "7E0_0142_VPWR": "14.2",
                })
                writer.writerow({
                    "timestamp_iso": "t1", "elapsed_s": "1.1", "req_per_sec": "20.0", "tag": "drive",
                    "hv_kw": "-4.0", "ice_kw": "0.0", "bsfc_gkwh": "", "dcdc_kw": "",
                    "7E0_010D_VSS": "25", "7E0_010C_RPM": "0", "7E2_0149_APP_D": "0", "7E2_019A_HEV_BATT_A": "-20.0",
                    "7B0_211F_COROLLAHYBRID_STOP_LIGHT_SW": "1", "7B0_2107_COROLLAHYBRID_WHEEL_CYLINDER_PRESSURE": "1.6",
                    "7B0_2148_COROLLAHYBRID_FR_REGEN_OPERATION": "50", "7D2_221069_COROLLAHYBRID_MOTOR_REGENERATIVE_BREAK": "12.5",
                    "7E0_0105_ECT": "68", "7E0_0142_VPWR": "14.1",
                })

            csv_report = ac.analyze_csv_logs([csv_path])
            self.assertIn("Sign convention (+=discharge, -=regen): CONFIRMED", csv_report)
            self.assertIn("first ICE-off ECT=68.0C", csv_report)
            self.assertIn("Regen unit check", csv_report)
            self.assertIn("BSFC (ice_kw>=2kW):", csv_report)


if __name__ == "__main__":
    unittest.main()

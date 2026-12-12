package com.tomwi.hybriddash.core

import com.tomwi.hybriddash.core.obd.probe.ObdProbeRunner
import com.tomwi.hybriddash.core.obd.probe.ProbePreset
import com.tomwi.hybriddash.core.obd.probe.ProbeRequest
import com.tomwi.hybriddash.core.obd.protocol.ElmResponseParser
import com.tomwi.hybriddash.core.obd.protocol.ParsedResponse
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.sim.MockElmAdapter
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ObdProbeRunnerTest {
    @Test fun `parser strips extended address byte when extendedAddressing is true`() {
        val parsed = ElmResponseParser.parse(
            "7582A1008611020212223\r7582A2124250000000000\r\r>",
            extendedAddressing = true,
        ) as ParsedResponse.Frames
        val payload = parsed.payloads.getValue("758")
        assertEquals("6110202122232425", payload.joinToString("") { "%02X".format(it) })
    }

    @Test fun `probe runner enforces read-only safety and rescues extended TPMS with ATFCSD2A300000`() = runTest {
        val sent = mutableListOf<String>()
        var fcExplicit = false
        var eax: String? = null

        val fakeTransport = object : ObdTransport {
            override val description = "FakeAdapter"
            override suspend fun connect() = Unit
            override suspend fun close() = Unit
            override suspend fun exchange(command: String, timeoutMs: Long): String {
                sent += command
                return when {
                    command == "ATZ" -> "ELM327 v1.4b\r\r>"
                    command == "ATI" -> "ELM327 v1.4b\r\r>"
                    command == "STI" -> "STN1155 v5.6.15\r\r>"
                    command == "ATRV" -> "14.3V\r\r>"
                    command.startsWith("ATCEA") -> {
                        eax = command.removePrefix("ATCEA").ifEmpty { null }
                        "OK\r\r>"
                    }
                    command == "ATFCSM1" -> {
                        fcExplicit = true
                        "OK\r\r>"
                    }
                    command == "ATFCSM0" -> {
                        fcExplicit = false
                        "OK\r\r>"
                    }
                    command.startsWith("AT") -> "OK\r\r>"
                    command == "2110" && eax == "2A" -> {
                        if (!fcExplicit) "NO DATA\r\r>"
                        else "7582A1008611020212223\r7582A2124250000000000\r\r>"
                    }
                    else -> "NO DATA\r\r>"
                }
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                ObdProbeRunner.runSingle(
                    fakeTransport,
                    ProbeRequest(hdr = "750", rax = "758", service = "2E", pid = "1000"),
                )
            }
        }

        val report = ObdProbeRunner.runSingle(
            fakeTransport,
            ProbeRequest(hdr = "750", rax = "758", eax = "2A", service = "21", pid = "10", fcm1Hint = true),
            tag = "tpms-check",
        )
        val entry = report.entries.single()
        assertEquals("data", entry.outcome)
        assertEquals("explicit_rescue", entry.flowControl)
        assertEquals("202122232425", entry.dataHex)
        assertTrue(sent.contains("ATCEA2A"))
        assertTrue(sent.contains("ATFCSD2A300000"))
        assertTrue(sent.contains("ATFCSM0"))
        assertTrue(sent.contains("ATCEA"))
        assertTrue(report.toJson().contains("\"tpms-check\""))
    }

    @Test fun `profile preset runs cleanly against MockElmAdapter`() = runTest {
        val profile = VehicleProfile.load()
        val mock = MockElmAdapter(profile, clockMs = { testScheduler.currentTime })
        mock.connect()
        val report = ObdProbeRunner.runPreset(mock, profile, ProbePreset.PROFILE_CHECK, tag = "sim")
        assertEquals(profile.commands.size, report.entries.size)
        assertTrue(report.entries.count { it.outcome == "data" } >= 30)
    }

    @Test fun `rawCaf0 sends 8-byte padded ISO-TP frame and restores ATCAF1`() = runTest {
        val sent = mutableListOf<String>()
        var caf = true
        val fakeTransport = object : ObdTransport {
            override val description = "FakeRawAdapter"
            override suspend fun connect() = Unit
            override suspend fun close() = Unit
            override suspend fun exchange(command: String, timeoutMs: Long): String {
                sent += command
                return when (command) {
                    "ATZ", "ATI", "ATRV" -> "ELM327 v1.4b\r\r>"
                    "STI" -> "STN1155 v5.6.15\r\r>"
                    "ATCAF0" -> {
                        caf = false
                        "OK\r\r>"
                    }
                    "ATCAF1" -> {
                        caf = true
                        "OK\r\r>"
                    }
                    "2A02211000000000" -> if (!caf) "758F1066110AABBCCDD00\r\r>" else "?\r\r>"
                    else -> if (command.startsWith("AT")) "OK\r\r>" else "NO DATA\r\r>"
                }
            }
        }

        val req = ProbeRequest(
            hdr = "750",
            rax = "*",
            eax = "2A",
            service = "21",
            pid = "10",
            label = "Raw TPMS peek",
            rawCaf0 = true,
        )
        val report = ObdProbeRunner.runSingle(fakeTransport, req, tag = "raw-tpms")
        val entry = report.entries.single()
        assertEquals("data", entry.outcome)
        assertEquals("raw_caf0", entry.flowControl)
        assertEquals("758F1066110AABBCCDD00", entry.dataHex)
        assertTrue(sent.contains("ATCAF0"))
        assertTrue(sent.contains("ATCRA"))
        assertTrue(sent.contains("2A02211000000000"))
        assertTrue(sent.last() == "ATCAF1")
    }

    @Test fun `missing pids and hv battery presets sweep TPMS mode 21 and 7D2 battery DIDs within read-only safety`() {
        val profile = VehicleProfile.load()
        val reqs = ObdProbeRunner.buildPresetRequests(ProbePreset.MISSING_PIDS, profile)
        val cellReqs = ObdProbeRunner.buildPresetRequests(ProbePreset.HV_BATTERY_CELLS, profile)
        val tpmsReqs = ObdProbeRunner.buildPresetRequests(ProbePreset.TPMS_DISCOVERY, profile)
        assertTrue(reqs.any { it.hdr == "750" && it.eax == "2A" && it.testerAddr == "2A" && it.service == "21" && it.pid == "30" })
        assertTrue(tpmsReqs.any { it.hdr == "750" && it.eax == "2A" && it.testerAddr == "2A" && it.service == "21" && it.pid == "01" })
        assertTrue(tpmsReqs.any { it.hdr == "750" && it.eax == "2A" && it.testerAddr == "2A" && it.service == "21" && it.pid == "3F" })
        assertTrue(reqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "1809" })
        assertTrue(reqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "1813" })
        assertTrue(reqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "15F7" })
        assertTrue(reqs.any { it.hdr == "7DF" && it.service == "01" && it.pid == "05" })
        assertTrue(cellReqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "1807" })
        assertTrue(cellReqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "1809" })
        assertTrue(cellReqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "1813" })
        assertTrue(cellReqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "180B" })
        assertTrue(cellReqs.any { it.hdr == "7D2" && it.service == "22" && it.pid == "1805" })
        (reqs + cellReqs + tpmsReqs).forEach { r ->
            com.tomwi.hybriddash.core.obd.protocol.ObdSafety.requireReadOnly(r.service, r.pid)
        }
    }

    @Test fun `diagnostic extras preset builds 32 read-only candidates across vehicle systems`() {
        val profile = VehicleProfile.load()
        val extras = ObdProbeRunner.buildPresetRequests(ProbePreset.DIAGNOSTIC_EXTRAS, profile)
        assertEquals(32, extras.size)
        assertTrue(extras.any { it.hdr == "7B0" && it.service == "21" && it.pid == "03" })
        assertTrue(extras.any { it.hdr == "700" && it.service == "22" && it.pid == "1043" })
        assertTrue(extras.any { it.hdr == "700" && it.service == "22" && it.pid == "1F6D" })
        assertTrue(extras.any { it.hdr == "7C4" && it.service == "21" && it.pid == "3C" })
        assertTrue(extras.any { it.hdr == "7D2" && it.service == "22" && it.pid == "1112" })
        extras.forEach { r ->
            com.tomwi.hybriddash.core.obd.protocol.ObdSafety.requireReadOnly(r.service, r.pid)
        }
    }

    @Test fun `body comfort settings preset builds 60 read-only 7C0 and 750 probes`() {
        val profile = VehicleProfile.load()
        val reqs = ObdProbeRunner.buildPresetRequests(ProbePreset.BODY_COMFORT_SETTINGS, profile)
        assertEquals(60, reqs.size)
        assertTrue(reqs.any { it.hdr == "7C0" && it.service == "21" && it.pid == "A1" })
        val a7 = reqs.single { it.hdr == "7C0" && it.service == "21" && it.pid == "A7" }
        assertEquals(3, a7.signals.size)
        val ac = reqs.single { it.hdr == "7C0" && it.service == "21" && it.pid == "AC" }
        assertEquals(1, ac.signals.size)
        assertTrue(reqs.any { it.hdr == "750" && it.eax == "40" && it.service == "21" && it.pid == "00" })
        assertTrue(reqs.any { it.hdr == "750" && it.eax == "40" && it.service == "21" && it.pid == "A0" })
        assertTrue(reqs.any { it.hdr == "750" && it.eax == "40" && it.service == "22" && it.pid == "F187" })
        assertTrue(reqs.any { it.hdr == "750" && it.eax == "B0" && it.service == "21" && it.pid == "00" })
        assertTrue(reqs.any { it.hdr == "750" && it.eax == "B5" && it.service == "21" && it.pid == "00" })
        reqs.forEach { r ->
            com.tomwi.hybriddash.core.obd.protocol.ObdSafety.requireReadOnly(r.service, r.pid)
        }
    }
}

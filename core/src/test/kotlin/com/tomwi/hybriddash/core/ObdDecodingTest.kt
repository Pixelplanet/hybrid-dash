package com.tomwi.hybriddash.core

import com.tomwi.hybriddash.core.obd.protocol.ElmClient
import com.tomwi.hybriddash.core.obd.protocol.ElmResponseParser
import com.tomwi.hybriddash.core.obd.protocol.ObdResult
import com.tomwi.hybriddash.core.obd.protocol.ParsedResponse
import com.tomwi.hybriddash.core.obd.signals.ObdCommand
import com.tomwi.hybriddash.core.obd.signals.SignalCodec
import com.tomwi.hybriddash.core.obd.signals.SignalFormat
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.sim.MockElmAdapter
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Response/expected pairs are real captures from OBDb and the owner's MY2022 Corolla Hybrid 2.0L. */
class ObdDecodingTest {
    private val profile = VehicleProfile.load()

    private fun command(key: String): ObdCommand = profile.commands.single { it.key == key }

    private fun decode(key: String, response: String, role: SignalRole): Double? {
        val cmd = command(key)
        val frames = ElmResponseParser.parse(response, extendedAddressing = cmd.eax != null) as ParsedResponse.Frames
        val payload = frames.payloads.getValue(cmd.rax)
        val data = payload.copyOfRange(1 + cmd.pid.length / 2, payload.size)
        return SignalCodec.decode(cmd.signals.single { it.role == role }.fmt, data)
    }

    @Test fun `mode 01 single frames from a 2022 car`() {
        assertEquals(957.0, decode("7DF.010C", "7E804410C0EF4\r\r>", SignalRole.ICE_RPM)!!, 0.001)
        assertEquals(1.88, decode("7DF.019D", "7E806419D005E005E", SignalRole.FUEL_RATE_GS)!!, 0.001)
        assertEquals(20.0, decode("7DF.0162", "7E803416291", SignalRole.ICE_TORQUE_PCT)!!, 0.001)
        assertEquals(147.0, decode("7DF.0163", "7E80441630093", SignalRole.ICE_TORQUE_REF_NM)!!, 0.001)
        assertEquals(238.0, decode("7DF.0163", "7E804416300EE", SignalRole.ICE_TORQUE_REF_NM)!!, 0.001)
        assertEquals(14.345, decode("7DF.0142", "7E80441423809", SignalRole.AUX_V)!!, 0.001)
    }

    @Test fun `picks the addressed ECU when several answer`() {
        val response = "7E804410C0EF4\r7EB04410C3E00\r7EE04410C1700"
        assertEquals(957.0, decode("7DF.010C", response, SignalRole.ICE_RPM)!!, 0.001)
    }

    @Test fun `multi frame UDS and MY2022 captures decode accurately`() {
        val hvMode01 = "7EA1008419A0E0040C0\r7EE1008419A060040C0\r7EA21FFCE0000000000\r7EE21FFD30000000000"
        assertEquals(259.0, decode("7DF.019A", hvMode01, SignalRole.HV_VOLTAGE)!!, 0.01)
        assertEquals(-5.0, decode("7DF.019A", hvMode01, SignalRole.HV_CURRENT)!!, 0.01)

        val hv = "7DA1009621F9A0E002C\r7DA21C0049000000000"
        assertEquals(179.0, decode("7D2.221F9A", hv, SignalRole.HV_VOLTAGE)!!, 0.01)
        assertEquals(116.8, decode("7D2.221F9A", hv, SignalRole.HV_CURRENT)!!, 0.001)
        val charging = "7DA1009621F9A0E0032\r7DA2180FF4C00000000"
        assertEquals(-18.0, decode("7D2.221F9A", charging, SignalRole.HV_CURRENT)!!, 0.001)
        val mg2 = "7DA100C6210A187D77E\r7DA213102007E370400"
        assertEquals(2007.0, decode("7D2.2210A1", mg2, SignalRole.MG2_RPM)!!, 0.001)
        assertEquals(-57.125, decode("7D2.2210A1", mg2, SignalRole.MG2_TORQUE_NM)!!, 0.001)
        assertEquals(79.60784, decode("7D2.221F5B", "7DA04621F5BCB", SignalRole.HV_SOC)!!, 0.0001)

        // MY2022 7D2 221814 (3 HV pack temp sensors in Celsius)
        val hvTemps = "7DA10096218143CBA3E\r7DA21113CA100000000"
        assertEquals(10.73, decode("7D2.221814", hvTemps, SignalRole.HV_TEMP_1_C)!!, 0.02)
        assertEquals(12.07, decode("7D2.221814", hvTemps, SignalRole.HV_TEMP_2_C)!!, 0.02)
        assertEquals(10.63, decode("7D2.221814", hvTemps, SignalRole.HV_TEMP_3_C)!!, 0.02)

        // MY2022 7B0 21A3 brake solenoids (released vs pressed) & 7B0 2158 regen cooperation
        assertEquals(0.0, decode("7B0.21A3", "7B80661A300232C45", SignalRole.BRAKE_SLA_MA)!!, 0.1)
        assertEquals(35.0, decode("7B0.21A3", "7B80661A300232C45", SignalRole.BRAKE_SLR_MA)!!, 0.1)
        assertEquals(68.0, decode("7B0.21A3", "7B80661A300442C4D", SignalRole.BRAKE_SLR_MA)!!, 0.1)
        assertEquals(1.0, decode("7B0.2158", "7B803615880", SignalRole.REGEN_COOPERATION)!!, 0.01)

        // MY2022 7D2 2215F7 12V battery current & 7D2 221076 READY flag
        assertEquals(1.816, decode("7D2.2215F7", "7DA056215F781DC", SignalRole.AUX_CURRENT_A)!!, 0.01)
        assertEquals(-56.251, decode("7D2.2215F7", "7DA056215F74667", SignalRole.AUX_CURRENT_A)!!, 0.01)
        assertEquals(1.0, decode("7D2.221076", "7DA056210760F03", SignalRole.READY_STATE)!!, 0.01)
        assertEquals(0.0, decode("7D2.221076", "7DA056210760F02", SignalRole.READY_STATE)!!, 0.01)

        // Newly verified MY2022 HV battery health PIDs from real capture 2026-12-02
        assertEquals(-26.55, decode("7D2.221807", "7DA0762180775A185BE", SignalRole.HV_WIN_KW)!!, 0.02)
        assertEquals(14.70, decode("7D2.221807", "7DA0762180775A185BE", SignalRole.HV_WOUT_KW)!!, 0.02)
        assertEquals(7.77, decode("7D2.22180B", "7DA0562180B39C5", SignalRole.HV_INTAKE_C)!!, 0.02)

        val blk1809 = "7DA1017621809376C37\r7DA21536EB86EE16E66\r7DA226F0A6EB8374337\r7DA236C379500000000"
        assertEquals(17.319, decode("7D2.221809", blk1809, SignalRole.HV_BLK_V_1)!!, 0.01)
        assertEquals(34.500, decode("7D2.221809", blk1809, SignalRole.HV_BLK_V_5)!!, 0.01)
        assertEquals(17.369, decode("7D2.221809", blk1809, SignalRole.HV_BLK_V_10)!!, 0.01)

        val sum180A = "7DA100A62180A0A0409\r7DA2137333795000000"
        assertEquals(4.0, decode("7D2.22180A", sum180A, SignalRole.HV_BLK_MIN_IDX)!!, 0.01)
        assertEquals(9.0, decode("7D2.22180A", sum180A, SignalRole.HV_BLK_MAX_IDX)!!, 0.01)
        assertEquals(17.250, decode("7D2.22180A", sum180A, SignalRole.HV_BLK_MIN_V)!!, 0.01)
        assertEquals(17.369, decode("7D2.22180A", sum180A, SignalRole.HV_BLK_MAX_V)!!, 0.01)

        val res1813 = "7DA100D621813171616\r7DA2116161616161717"
        assertEquals(23.0, decode("7D2.221813", res1813, SignalRole.HV_BLK_R_1)!!, 0.01)
        assertEquals(22.0, decode("7D2.221813", res1813, SignalRole.HV_BLK_R_5)!!, 0.01)
        assertEquals(23.0, decode("7D2.221813", res1813, SignalRole.HV_BLK_R_10)!!, 0.01)

        // Newly enabled MY2022 7D2 PIDs (shift, SOC window, odometer, 12V lifetime health)
        assertEquals(68.0, decode("7D2.22106C", "7DA0662106C758874", SignalRole.HV_SOC_MAX)!!, 0.01)
        assertEquals(58.0, decode("7D2.22106C", "7DA0662106C758874", SignalRole.HV_SOC_MIN)!!, 0.01)
        assertEquals(0.0, decode("7D2.221061", "7DA056210610001", SignalRole.SHIFT_GEAR)!!, 0.01)
        assertEquals(26888.2, decode("7D2.221FA6", "7DA07621FA600041A52", SignalRole.ODOMETER_KM)!!, 0.1)
        assertEquals(45.0, decode("7D2.2215E5", "7DA046215E55A", SignalRole.AUX_CAPACITY_AH)!!, 0.01)
        val aux15E8 = "7DA10146215E800003B\r7DA21280000047C5757\r7DA22005D000009D5EE"
        assertEquals(1514.4, decode("7D2.2215E8", aux15E8, SignalRole.AUX_AH_IN)!!, 0.1)
        assertEquals(114.8, decode("7D2.2215E8", aux15E8, SignalRole.AUX_AH_OUT)!!, 0.1)
        assertEquals(93.0, decode("7D2.2215E8", aux15E8, SignalRole.READY_HOURS)!!, 0.1)

        // Real Dec 4 TPMS capture on 750:2A (pressures 2.29 / 2.28 / 2.28 / 2.03 bar, temps 17/16/14/14 C, threshold 1.91 bar)
        val tpmsP = "7582A10076130A2A1A1\r7582A21930000000000"
        assertEquals(2.293, decode("750.2130", tpmsP, SignalRole.TPMS_PRESSURE_1_BAR)!!, 0.01)
        assertEquals(2.276, decode("750.2130", tpmsP, SignalRole.TPMS_PRESSURE_2_BAR)!!, 0.01)
        assertEquals(2.276, decode("750.2130", tpmsP, SignalRole.TPMS_PRESSURE_3_BAR)!!, 0.01)
        assertEquals(2.034, decode("750.2130", tpmsP, SignalRole.TPMS_PRESSURE_4_BAR)!!, 0.01)

        val tpmsT = "7582A10076116393836\r7582A21360000000000"
        assertEquals(17.0, decode("750.2116", tpmsT, SignalRole.TPMS_TEMP_1_C)!!, 0.1)
        assertEquals(16.0, decode("750.2116", tpmsT, SignalRole.TPMS_TEMP_2_C)!!, 0.1)
        assertEquals(14.0, decode("750.2116", tpmsT, SignalRole.TPMS_TEMP_3_C)!!, 0.1)
        assertEquals(14.0, decode("750.2116", tpmsT, SignalRole.TPMS_TEMP_4_C)!!, 0.1)

        val tpmsThr = "7582A100761328C8C8C\r7582A218C0000000000"
        assertEquals(1.914, decode("750.2132", tpmsThr, SignalRole.TPMS_THRESHOLD_1_BAR)!!, 0.01)
        assertEquals(1.914, decode("750.2132", tpmsThr, SignalRole.TPMS_THRESHOLD_4_BAR)!!, 0.01)

        // Real Dec 4 diagnostic extras (knock, misfires, yaw rate, steering wheel angle)
        val knockRaw = "7080762105C82607FA0"
        assertEquals(19.0, decode("700.22105C", knockRaw, SignalRole.KNOCK_LEARNED_DEG)!!, 0.1)
        assertEquals(-3.0, decode("700.22105C", knockRaw, SignalRole.KNOCK_FEEDBACK_DEG)!!, 0.1)

        val misAllRaw = "70810086210A5000108\r7082100FF0000000000"
        assertEquals(0.0, decode("700.2210A5", misAllRaw, SignalRole.MISFIRE_TOTAL)!!, 0.01)

        val misCylRaw = "708076210A700000000"
        assertEquals(0.0, decode("700.2210A7", misCylRaw, SignalRole.MISFIRE_CYL_1)!!, 0.01)
        assertEquals(0.0, decode("700.2210A7", misCylRaw, SignalRole.MISFIRE_CYL_4)!!, 0.01)

        val steerRaw = "7B8100961470000807F\r7B821F6000000000000"
        assertEquals(0.0, decode("7B0.2147", steerRaw, SignalRole.YAW_RATE_DPS)!!, 0.01)
        assertEquals(-1.0, decode("7B0.2147", steerRaw, SignalRole.STEER_ANGLE_DEG)!!, 0.05)

        // Newly verified Dec 4 diagnostic_extras capture (wheel speeds, EWP, fuel rail, VVT, GPF, B1S2, HVAC)
        assertEquals(0.0, decode("7B0.2103", "7B806610300000000", SignalRole.WHEEL_SPEED_FL_KMH)!!, 0.01)
        assertEquals(1975.0, decode("700.221043", "708056210434F4F", SignalRole.EWP_TARGET_RPM)!!, 1.0)
        assertEquals(1975.0, decode("700.221043", "708056210434F4F", SignalRole.EWP_ACTUAL_RPM)!!, 1.0)
        assertEquals(0.0, decode("700.221046", "7080462104600", SignalRole.RAD_FAN_DUTY_PCT)!!, 0.1)
        val railRaw = "708100E621F6D1B058C\r708210599000028002B\r7082200000000000000"
        assertEquals(14200.0, decode("700.221F6D", railRaw, SignalRole.HFP_TARGET_KPA)!!, 1.0)
        assertEquals(14330.0, decode("700.221F6D", railRaw, SignalRole.HFP_ACTUAL_KPA)!!, 1.0)
        assertEquals(430.0, decode("700.221F6D", railRaw, SignalRole.LFP_KPA)!!, 1.0)
        assertEquals(9.85, decode("700.221087", "7080562108703F1", SignalRole.VVT_INTAKE_DEG)!!, 0.02)
        assertEquals(26.32, decode("700.221088", "708056210880A88", SignalRole.VVT_EXHAUST_DEG)!!, 0.02)
        val gpfRaw = "708100A621F7A010043\r7082100000000000000"
        assertEquals(0.67, decode("700.221F7A", gpfRaw, SignalRole.GPF_DIFF_P_KPA)!!, 0.01)
        assertEquals(228.9, decode("700.221F3E", "70805621F3E0A81", SignalRole.CATALYST_B1S2_C)!!, 0.1)
        assertEquals(10690.0, decode("700.22106C", "7080562106C29C2", SignalRole.DIST_SINCE_12V_RESET_KM)!!, 1.0)
        assertEquals(4.0, decode("7C4.213C", "7CC03613C04", SignalRole.HVAC_BLOWER_LEVEL)!!, 0.1)
        assertEquals(15.1, decode("7C4.214B", "7CC03614B80", SignalRole.HVAC_EVAP_C)!!, 0.1)
    }

    @Test fun `client hardens protocol fallback, 7DF filter clearing, and explicit flow control`() = runTest {
        val adapter = MockElmAdapter(
            profile,
            requireAutoProtocol = true,
            requireExplicitFcKeys = setOf("7C0.221022"),
        )
        val client = ElmClient(adapter)
        val info = client.initialize()
        assertTrue(info.isStn)
        assertEquals("14.3V", info.adapterVolts)

        // First Mode 01 on 7DF falls back ATSP6 -> ATSP0 cleanly and clears ATCRA so 7EA also answers
        assertTrue(client.request(command("7DF.010C")) is ObdResult.Data)
        assertTrue(client.request(command("7DF.019A")) is ObdResult.Data)
        // Extended addressing 750:2A configures ATCEA2A + ATTA2A + ATFCSD2A300000, then clears cleanly on 7DF
        assertTrue(client.request(command("750.2130")) is ObdResult.Data)
        assertTrue(client.request(command("750.2116")) is ObdResult.Data)
        assertTrue(client.request(command("7DF.010C")) is ObdResult.Data)
        // Truncated 7C0 221022 triggers ATFCSH7C0 + ATFCSD300000 + ATFCSM1 rescue and succeeds
        assertTrue(client.request(command("7C0.221022")) is ObdResult.Data)
    }

    @Test fun `client raises ATST32 and ATAT1 for extended addressing and restores ATST08 afterwards`() = runTest {
        val delegate = MockElmAdapter(profile)
        val sent = mutableListOf<String>()
        val recorder = object : ObdTransport {
            override val description = delegate.description
            override suspend fun connect() = delegate.connect()
            override suspend fun close() = delegate.close()
            override suspend fun exchange(command: String, timeoutMs: Long): String {
                sent += command
                return delegate.exchange(command, timeoutMs)
            }
        }
        val client = ElmClient(recorder)
        assertTrue(client.initialize().isStn)

        sent.clear()
        assertTrue(client.request(command("750.2130")) is ObdResult.Data)
        assertTrue("Expected ATCEA2A in $sent", "ATCEA2A" in sent)
        assertTrue("Expected ATAT1 in $sent", "ATAT1" in sent)
        assertTrue("Expected ATST32 in $sent", "ATST32" in sent)

        sent.clear()
        assertTrue(client.request(command("7DF.010C")) is ObdResult.Data)
        assertTrue("Expected ATCEA in $sent", "ATCEA" in sent)
        assertTrue("Expected ATAT2 in $sent", "ATAT2" in sent)
        assertTrue("Expected ATST08 in $sent", "ATST08" in sent)
    }

    @Test fun `adapter errors and edge cases`() {
        assertEquals(ParsedResponse.NoData, ElmResponseParser.parse("NO DATA\r\r>"))
        assertEquals(ParsedResponse.NoData, ElmResponseParser.parse("SEARCHING...\r>"))
        assertTrue(ElmResponseParser.parse("CAN ERROR\r>") is ParsedResponse.Error)
        assertTrue(ElmResponseParser.parse("?\r>") is ParsedResponse.Error)
        assertTrue("truncated", ElmResponseParser.parse("7DA1009621F9A0E002C") is ParsedResponse.Error)
        val pending = ElmResponseParser.parse("7DA037F2278\r7DA04621F5BCB") as ParsedResponse.Frames
        assertEquals(0x62.toByte(), pending.payloads.getValue("7DA")[0])
        val negative = ElmResponseParser.parse("7DA037F2231") as ParsedResponse.Frames
        assertEquals(0x7F.toByte(), negative.payloads.getValue("7DA")[0])
    }

    @Test fun `codec handles short data, null markers and round trips`() {
        assertNull(SignalCodec.decode(SignalFormat(bix = 16, len = 16), byteArrayOf(1, 2, 3)))
        assertNull(SignalCodec.decode(SignalFormat(len = 8, nullmax = 255.0), byteArrayOf(0xFF.toByte())))
        for (cmd in profile.commands) for (signal in cmd.signals) {
            val data = ByteArray(cmd.dataLength)
            val fmt = signal.fmt.copy(nullmin = null, nullmax = null)
            val step = fmt.mul / fmt.div
            val value = fmt.add + step
            SignalCodec.encode(fmt, value, data)
            assertEquals("${cmd.key} ${signal.id}", value, SignalCodec.decode(fmt, data)!!, step / 2 + 1e-9)
        }
    }
}

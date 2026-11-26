package com.tomwi.hybriddash.core

import com.tomwi.hybriddash.core.obd.protocol.ElmResponseParser
import com.tomwi.hybriddash.core.obd.protocol.ParsedResponse
import com.tomwi.hybriddash.core.obd.signals.ObdCommand
import com.tomwi.hybriddash.core.obd.signals.SignalCodec
import com.tomwi.hybriddash.core.obd.signals.SignalFormat
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Response/expected pairs are real captures from the OBDb Toyota-Corolla-Hybrid test cases. */
class ObdDecodingTest {
    private val profile = VehicleProfile.load()

    private fun command(key: String): ObdCommand = profile.commands.single { it.key == key }

    private fun decode(key: String, response: String, role: SignalRole): Double? {
        val cmd = command(key)
        val frames = ElmResponseParser.parse(response) as ParsedResponse.Frames
        val payload = frames.payloads.getValue(cmd.rax)
        val data = payload.copyOfRange(1 + cmd.pid.length / 2, payload.size)
        return SignalCodec.decode(cmd.signals.single { it.role == role }.fmt, data)
    }

    @Test fun `mode 01 single frames from a 2022 car`() {
        assertEquals(957.0, decode("7E0.010C", "7E804410C0EF4\r\r>", SignalRole.ICE_RPM)!!, 0.001)
        assertEquals(1.88, decode("7E0.019D", "7E806419D005E005E", SignalRole.FUEL_RATE_GS)!!, 0.001)
        assertEquals(20.0, decode("7E0.0162", "7E803416291", SignalRole.ICE_TORQUE_PCT)!!, 0.001)
        assertEquals(147.0, decode("7E0.0163", "7E80441630093", SignalRole.ICE_TORQUE_REF_NM)!!, 0.001)
    }

    @Test fun `picks the addressed ECU when several answer`() {
        val response = "7E804410C0EF4\r7EB04410C3E00\r7EE04410C1700"
        assertEquals(957.0, decode("7E0.010C", response, SignalRole.ICE_RPM)!!, 0.001)
    }

    @Test fun `multi frame UDS responses are reassembled`() {
        val hv = "7DA1009621F9A0E002C\r7DA21C0049000000000"
        assertEquals(179.0, decode("7D2.221F9A", hv, SignalRole.HV_VOLTAGE)!!, 0.01)
        assertEquals(116.8, decode("7D2.221F9A", hv, SignalRole.HV_CURRENT)!!, 0.001)
        val charging = "7DA1009621F9A0E0032\r7DA2180FF4C00000000"
        assertEquals(-18.0, decode("7D2.221F9A", charging, SignalRole.HV_CURRENT)!!, 0.001)
        val mg2 = "7DA100C6210A187D77E\r7DA213102007E370400"
        assertEquals(2007.0, decode("7D2.2210A1", mg2, SignalRole.MG2_RPM)!!, 0.001)
        assertEquals(-57.125, decode("7D2.2210A1", mg2, SignalRole.MG2_TORQUE_NM)!!, 0.001)
        assertEquals(79.60784, decode("7D2.221F5B", "7DA04621F5BCB", SignalRole.HV_SOC)!!, 0.0001)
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

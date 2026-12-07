package com.tomwi.hybriddash.core

import com.tomwi.hybriddash.core.domain.TelemetrySession
import com.tomwi.hybriddash.core.domain.model.BrakeState
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.repository.TelemetryRepository
import com.tomwi.hybriddash.core.obd.protocol.ElmClient
import com.tomwi.hybriddash.core.obd.protocol.ObdResult
import com.tomwi.hybriddash.core.obd.protocol.ObdSafety
import com.tomwi.hybriddash.core.obd.sim.DriveSimulator
import com.tomwi.hybriddash.core.obd.sim.MockElmAdapter
import com.tomwi.hybriddash.core.obd.sim.ReplayElmAdapter
import com.tomwi.hybriddash.core.obd.signals.Confidence
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EndToEndTest {
    private val profile = VehicleProfile.load()

    @Test fun `profile only contains read-only requests and a verified baseline`() {
        profile.commands.forEach { ObdSafety.requireReadOnly(it.service, it.pid) }
        assertEquals(profile.commands.size, profile.commands.map { it.key }.toSet().size)
        val baseline = profile.commands.filter { it.confidence == Confidence.VERIFIED_2022 && it.enabled }
        val roles = baseline.flatMap { c -> c.signals.mapNotNull { it.role } }.toSet()
        assertTrue(roles.containsAll(listOf(
            SignalRole.ICE_RPM, SignalRole.SPEED_KMH, SignalRole.ICE_TORQUE_PCT, SignalRole.ICE_TORQUE_REF_NM,
            SignalRole.FUEL_RATE_GS, SignalRole.HV_VOLTAGE, SignalRole.HV_CURRENT, SignalRole.HV_SOC, SignalRole.COOLANT_C,
        )))
        assertEquals(SignalRole.entries.toSet(), DriveSimulator().values().keys)
    }

    @Test fun `client refuses anything but read services`() = runTest {
        val client = ElmClient(MockElmAdapter(profile, clockMs = { testScheduler.currentTime }))
        client.initialize()
        assertTrue(client.adapter!!.isStn)
        for (service in listOf("04", "10", "27", "2E", "2F", "31", "3E")) {
            assertThrows(IllegalArgumentException::class.java) {
                kotlinx.coroutines.runBlocking { client.request("7D2", "7DA", service, "1F9A") }
            }
        }
        assertTrue(client.request("7DF", "7E8", "01", "0C") is ObdResult.Data)
        assertEquals(ObdResult.NoData, client.request("7DF", "7E8", "22", "FFFF"))
    }

    private suspend fun kotlinx.coroutines.test.TestScope.drive(seconds: Long, unsupported: Set<String> = emptySet()): List<HybridTelemetryState> {
        val repository = TelemetryRepository()
        val clock = { testScheduler.currentTime }
        val session = TelemetrySession(MockElmAdapter(profile, clockMs = clock, unsupported = unsupported), profile, repository, clock)
        val states = mutableListOf<HybridTelemetryState>()
        val collector = backgroundScope.launch { repository.state.toList(states) }
        val job = backgroundScope.launch { session.run() }
        advanceTimeBy(seconds * 1000)
        job.cancel()
        collector.cancel()
        return states.filter { it.link == LinkState.LIVE }
    }

    @Test fun `simulated drive produces a full dashboard`() = runTest {
        val states = drive(280)
        assertTrue(states.maxOf { it.speedKmh ?: 0.0 } in 88.0..91.0)
        assertTrue(states.maxOf { it.iceKw ?: 0.0 } > 20)
        assertTrue(states.any { (it.hvKw ?: 0.0) < -5 })
        assertTrue(states.any { it.evMode })
        assertTrue(states.any { it.bsfcGkWh != null && it.bsfcGkWh!! in 200.0..260.0 })
        assertTrue(states.any { it.brake == BrakeState.REGEN } && states.any { it.brake == BrakeState.FRICTION })
        val last = states.last()
        assertTrue(last.brakeHistory.size >= 2)
        assertTrue(last.avgL100!! in 2.0..12.0)
        assertTrue(last.warmup != null && last.temps.inverterMotorC != null && last.socPct!! in 30.0..80.0)
        assertTrue(last.requestsPerSecond > 10)
        assertEquals(0, last.disabledCommands)
    }

    @Test fun `baseline dashboard survives a car that rejects every Toyota-specific PID`() = runTest {
        val enhanced = profile.commands.filter { it.service != "01" }.map { it.key }.toSet()
        val last = drive(60, unsupported = enhanced).last()
        assertEquals(profile.commands.count { it.enabled && it.key in enhanced && it.tier.name != "ON_DEMAND" }, last.disabledCommands)
        assertTrue(last.iceKw != null && last.hvKw != null && last.socPct != null && last.fuelRateGs != null)
        assertEquals(null, last.temps.inverterMotorC)
        assertEquals(BrakeState.NONE, last.brake)
    }

    @Test fun `session recovers into LIVE after initial IOException`() = runTest {
        val delegate = MockElmAdapter(profile, clockMs = { testScheduler.currentTime })
        var attempts = 0
        val flaky = object : ObdTransport {
            override val description = "FlakyAdapter"
            override suspend fun connect() {
                if (attempts++ == 0) throw IOException("RFCOMM connect failed")
                delegate.connect()
            }
            override suspend fun exchange(command: String, timeoutMs: Long) = delegate.exchange(command, timeoutMs)
            override suspend fun close() = delegate.close()
        }
        val repository = TelemetryRepository()
        val session = TelemetrySession(flaky, profile, repository, clockMs = { testScheduler.currentTime })
        val states = mutableListOf<HybridTelemetryState>()
        val collector = backgroundScope.launch { repository.state.toList(states) }
        val job = backgroundScope.launch { session.run() }
        advanceTimeBy(4_000)
        job.cancel()
        collector.cancel()
        assertTrue(states.any { it.link == LinkState.ERROR })
        assertTrue(states.any { it.link == LinkState.LIVE })
    }

    @Test fun `bundled MY2022 drive replay drives full stack from real car captures`() = runTest {
        val repository = TelemetryRepository()
        val clock = { testScheduler.currentTime }
        val replay = ReplayElmAdapter.loadBundled(profile, clockMs = clock, latencyMs = 10, speedMultiplier = 4.0)
        val session = TelemetrySession(replay, profile, repository, clock)
        val states = mutableListOf<HybridTelemetryState>()
        val collector = backgroundScope.launch { repository.state.toList(states) }
        val job = backgroundScope.launch { session.run() }
        advanceTimeBy(220_000)
        job.cancel()
        collector.cancel()

        val live = states.filter { it.link == LinkState.LIVE }
        assertTrue("Expected high-speed cruise", live.maxOf { it.speedKmh ?: 0.0 } >= 135.0)
        assertTrue("Expected redline pull", live.maxOf { it.iceKw ?: 0.0 } >= 120.0)
        assertTrue("Expected regen braking", live.any { it.brake == BrakeState.REGEN })
        assertTrue("Expected friction braking", live.any { it.brake == BrakeState.FRICTION })
        val last = live.last()
        assertTrue("Expected completed brake events", last.brakeHistory.isNotEmpty())
        assertTrue("Expected regenerative braking energy > 0", last.regenBrakeWh > 0.0)
        assertTrue("Expected engine charging energy > 0", last.engineChargeWh > 0.0)
        assertTrue("Expected trip ICE thermal efficiency in 20..45%", (last.tripIceThermalEffPct ?: 0.0) in 20.0..45.0)
        assertTrue("Expected trip hybrid thermal efficiency in 20..50%", (last.tripHybridThermalEffPct ?: 0.0) in 20.0..50.0)
        assertTrue("Expected HV pack max temp", (last.temps.hvMaxC ?: 0.0) in 10.0..25.0)
        assertTrue("Expected HV pack min temp", (last.temps.hvMinC ?: 0.0) in 10.0..25.0)
        assertTrue("Expected 14V bus", (last.auxVolts ?: 0.0) in 14.0..14.6)
        assertEquals(true, last.dcdcActive)
        assertEquals(0, last.disabledCommands)
    }

    @Test fun `session enters standby when all ECUs go silent and auto-recovers when car turns back on`() = runTest {
        val delegate = MockElmAdapter(profile, clockMs = { testScheduler.currentTime })
        var carAwake = true
        val toggleTransport = object : ObdTransport {
            override val description = "OBDLink LX"
            override suspend fun connect() = delegate.connect()
            override suspend fun close() = delegate.close()
            override suspend fun exchange(command: String, timeoutMs: Long): String {
                val clean = command.trim().uppercase()
                if (!carAwake && !clean.startsWith("AT") && !clean.startsWith("ST")) {
                    kotlinx.coroutines.delay(20)
                    return "NO DATA\r\r>"
                }
                return delegate.exchange(command, timeoutMs)
            }
        }
        val repository = TelemetryRepository()
        val session = TelemetrySession(toggleTransport, profile, repository, clockMs = { testScheduler.currentTime })
        val states = mutableListOf<HybridTelemetryState>()
        val collector = backgroundScope.launch { repository.state.toList(states) }
        val job = backgroundScope.launch { session.run() }

        advanceTimeBy(3_000)
        assertTrue(states.any { it.link == LinkState.LIVE })

        carAwake = false
        val beforeStandbyCount = states.size
        advanceTimeBy(12_000)
        val standbyStates = states.drop(beforeStandbyCount)
        assertTrue(standbyStates.any { it.link == LinkState.CONNECTING && it.source.contains("standby", ignoreCase = true) })

        carAwake = true
        val beforeWakeCount = states.size
        advanceTimeBy(6_000)
        val wokenStates = states.drop(beforeWakeCount)
        assertTrue(wokenStates.any { it.link == LinkState.LIVE })

        job.cancel()
        collector.cancel()
    }

    @Test fun `polling scheduler paces slow and background polls instead of bursting all commands in one cycle`() = runTest {
        val delegate = MockElmAdapter(profile, clockMs = { testScheduler.currentTime })
        val sentCommands = mutableListOf<String>()
        val spy = object : ObdTransport by delegate {
            override suspend fun exchange(command: String, timeoutMs: Long): String {
                val clean = command.trim().uppercase()
                if (!clean.startsWith("AT") && !clean.startsWith("ST")) {
                    sentCommands += clean
                }
                return delegate.exchange(command, timeoutMs)
            }
        }
        val client = ElmClient(spy)
        client.initialize()
        val scheduler = com.tomwi.hybriddash.core.obd.polling.PollingScheduler(client, profile, { testScheduler.currentTime })
        var fastCallbackFired = false
        var fastCallbackSize = 0
        val out = scheduler.runCycle(
            onFastComplete = { fastMap ->
                fastCallbackFired = true
                fastCallbackSize = fastMap.size
                // No background TPMS pressure should have run yet before FAST callback
                assertFalse(fastMap.containsKey(SignalRole.TPMS_PRESSURE_1_BAR))
            },
        )
        assertTrue(fastCallbackFired)
        assertTrue(fastCallbackSize > 0)
        // Must execute all FAST commands + at most 2 MEDIUM + at most 2 SLOW (well under 63!)
        assertTrue("Expected <= 12 OBD queries in first paced cycle, got ${sentCommands.size}", sentCommands.size <= 12)
        assertTrue(out.containsKey(SignalRole.ICE_RPM))
    }

    @Test fun `background tier is never starved by slow polls at realistic 1_2s cycle times`() = runTest {
        var simNow = 0L
        val delegate = MockElmAdapter(profile, clockMs = { simNow }, latencyMs = 5)
        val client = ElmClient(delegate)
        client.initialize()
        val scheduler = com.tomwi.hybriddash.core.obd.polling.PollingScheduler(client, profile, { simNow })
        val seenRoles = mutableSetOf<SignalRole>()
        repeat(35) {
            seenRoles += scheduler.runCycle().keys
            simNow += 1_200L
        }
        assertTrue("Expected ICE_TORQUE_REF_NM (0163)", SignalRole.ICE_TORQUE_REF_NM in seenRoles)
        assertTrue("Expected ODOMETER_KM (background)", SignalRole.ODOMETER_KM in seenRoles)
        assertTrue("Expected TPMS_PRESSURE_1_BAR (background)", SignalRole.TPMS_PRESSURE_1_BAR in seenRoles)
    }

    @Test fun `session recovers FAST commands after partial car-off silence and resets trip counters after long standby`() = runTest {
        val delegate = MockElmAdapter(profile, clockMs = { testScheduler.currentTime })
        var carAwake = true
        val toggleTransport = object : ObdTransport {
            override val description = "OBDLink LX"
            override suspend fun connect() = delegate.connect()
            override suspend fun close() = delegate.close()
            override suspend fun exchange(command: String, timeoutMs: Long): String {
                val clean = command.trim().uppercase()
                if (!carAwake && !clean.startsWith("AT") && !clean.startsWith("ST")) {
                    kotlinx.coroutines.delay(20)
                    return "NO DATA\r\r>"
                }
                return delegate.exchange(command, timeoutMs)
            }
        }
        val repository = TelemetryRepository()
        val session = TelemetrySession(toggleTransport, profile, repository, clockMs = { testScheduler.currentTime })
        val states = mutableListOf<HybridTelemetryState>()
        val collector = backgroundScope.launch { repository.state.toList(states) }
        val job = backgroundScope.launch { session.run() }

        // Drive 30s so distance, fuel, and ICE kW accumulate cleanly
        advanceTimeBy(30_000)
        val preStandbyLive = states.last { it.link == LinkState.LIVE }
        assertTrue("Expected tripKm > 0.05 before standby, got ${preStandbyLive.tripKm}", preStandbyLive.tripKm > 0.05)

        // Car turns off (> 35s standby triggers FAST disable -> standby -> reset -> 30s assembler reset threshold)
        carAwake = false
        advanceTimeBy(36_000)
        assertEquals(LinkState.CONNECTING, repository.state.value.link)

        // Car restarts: FAST commands (SPEED, ICE_RPM, ICE_KW) must recover AND tripKm must reset near 0
        carAwake = true
        val idxBeforeWake = states.size
        advanceTimeBy(8_000)
        val wakeLive = states.drop(idxBeforeWake).filter { it.link == LinkState.LIVE }
        assertTrue("Expected LIVE frames after wake", wakeLive.isNotEmpty())
        val firstWake = wakeLive.first()
        assertTrue("Expected SPEED_KMH to recover", wakeLive.any { it.speedKmh != null })
        assertTrue("Expected ICE_RPM to recover", wakeLive.any { it.iceRpm != null })
        assertTrue("Expected tripKm reset near 0 on new drive, got ${firstWake.tripKm}", firstWake.tripKm < 0.05)

        job.cancel()
        collector.cancel()
    }
}

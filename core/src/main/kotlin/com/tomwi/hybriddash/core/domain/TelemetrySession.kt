package com.tomwi.hybriddash.core.domain

import com.tomwi.hybriddash.core.domain.model.GpsFix
import com.tomwi.hybriddash.core.domain.model.HybridTelemetryState
import com.tomwi.hybriddash.core.domain.model.LinkState
import com.tomwi.hybriddash.core.domain.repository.TelemetryRepository
import com.tomwi.hybriddash.core.obd.polling.PollingScheduler
import com.tomwi.hybriddash.core.obd.protocol.ElmClient
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** Owns one adapter connection: connect, initialise, poll, publish, and reconnect with backoff on I/O errors. */
class TelemetrySession(
    private val transport: ObdTransport,
    private val profile: VehicleProfile,
    private val repository: TelemetryRepository,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val gpsProvider: (Double?, Long) -> GpsFix? = { _, _ -> null },
) {
    /** Runs until the calling coroutine is cancelled. */
    suspend fun run() {
        val assembler = TelemetryAssembler(transport.description)
        var backoffMs = 1000L
        while (true) {
            try {
                repository.publish(HybridTelemetryState(link = LinkState.CONNECTING, source = transport.description))
                transport.connect()
                val client = ElmClient(transport)
                client.initialize()
                val scheduler = PollingScheduler(client, profile, clockMs)
                backoffMs = 1000L
                var lastSpeedKmh: Double? = null
                while (true) {
                    val values = scheduler.runCycle()
                    values[SignalRole.SPEED_KMH]?.let { lastSpeedKmh = it }
                    val now = clockMs()
                    val gps = gpsProvider(lastSpeedKmh, now)
                    repository.publish(assembler.update(values, now, scheduler.stats, gps))
                    yield()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                repository.publish(repository.state.value.copy(link = LinkState.ERROR))
            } finally {
                withContext(NonCancellable) { transport.close() }
            }
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(30_000)
        }
    }
}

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
                var lastObdDataMs = clockMs()
                while (true) {
                    var fastPublishedKeys: Set<SignalRole> = emptySet()
                    val values = scheduler.runCycle(
                        onFastComplete = { fastValues ->
                            if (fastValues.isNotEmpty()) {
                                fastValues[SignalRole.SPEED_KMH]?.let { lastSpeedKmh = it }
                                val fastNow = clockMs()
                                lastObdDataMs = fastNow
                                val gps = gpsProvider(lastSpeedKmh, fastNow)
                                repository.publish(assembler.update(fastValues, fastNow, scheduler.stats, gps))
                                fastPublishedKeys = fastValues.keys.toSet()
                            }
                        },
                    )
                    values[SignalRole.SPEED_KMH]?.let { lastSpeedKmh = it }
                    val now = clockMs()
                    if (values.isNotEmpty()) {
                        lastObdDataMs = now
                        val remaining = if (fastPublishedKeys.isEmpty()) values else values.filterKeys { it !in fastPublishedKeys }
                        if (remaining.isNotEmpty() || fastPublishedKeys.isEmpty()) {
                            val gps = gpsProvider(lastSpeedKmh, now)
                            repository.publish(assembler.update(remaining, now, scheduler.stats, gps))
                        }
                    } else if (!scheduler.hasActiveCommands || (now - lastObdDataMs) >= ECU_STANDBY_MS) {
                        repository.publish(
                            HybridTelemetryState(
                                link = LinkState.CONNECTING,
                                source = "${transport.description} · Car off / standby",
                                timestampMs = now,
                            ),
                        )
                        delay(STANDBY_POLL_DELAY_MS)
                        if (!scheduler.hasActiveCommands) {
                            scheduler.resetDisabled()
                        }
                    } else {
                        val gps = gpsProvider(lastSpeedKmh, now)
                        repository.publish(assembler.update(values, now, scheduler.stats, gps))
                        delay(scheduler.msUntilNextPoll().coerceIn(50L, 1_000L))
                    }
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

    private companion object {
        const val ECU_STANDBY_MS = 5_000L
        const val STANDBY_POLL_DELAY_MS = 1_500L
    }
}

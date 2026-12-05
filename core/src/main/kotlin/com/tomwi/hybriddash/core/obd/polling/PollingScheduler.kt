package com.tomwi.hybriddash.core.obd.polling

import com.tomwi.hybriddash.core.obd.protocol.ElmClient
import com.tomwi.hybriddash.core.obd.protocol.ObdResult
import com.tomwi.hybriddash.core.obd.signals.ObdCommand
import com.tomwi.hybriddash.core.obd.signals.PollTier
import com.tomwi.hybriddash.core.obd.signals.SignalCodec
import com.tomwi.hybriddash.core.obd.signals.SignalRole
import com.tomwi.hybriddash.core.obd.signals.VehicleProfile

data class PollStats(val requests: Long = 0, val failures: Long = 0, val requestsPerSecond: Double = 0.0, val disabled: Set<String> = emptySet())

/**
 * Polls the enabled commands of a profile by tier. Commands are batched per ECU so the adapter
 * switches headers as rarely as possible, and a command that keeps getting no answer is dropped.
 */
class PollingScheduler(
    private val client: ElmClient,
    profile: VehicleProfile,
    private val clockMs: () -> Long,
    private val intervalsMs: Map<PollTier, Long> = mapOf(PollTier.FAST to 0L, PollTier.MEDIUM to 1000L, PollTier.SLOW to 5000L),
    private val maxConsecutiveFailures: Int = 3,
) {
    private class Entry(val command: ObdCommand, var lastPolledMs: Long? = null, var failures: Int = 0)

    private val entries = profile.commands.filter { it.enabled && it.tier in intervalsMs }.map(::Entry)
    private val disabled = linkedSetOf<String>()
    private var requests = 0L
    private var failures = 0L
    private var windowStartMs = clockMs()
    private var windowRequests = 0
    private var requestsPerSecond = 0.0

    val stats: PollStats get() = PollStats(requests, failures, requestsPerSecond, disabled.toSet())

    val hasActiveCommands: Boolean get() = disabled.size < entries.size

    fun msUntilNextPoll(): Long {
        val now = clockMs()
        var minWait = Long.MAX_VALUE
        for (entry in entries) {
            if (entry.command.key in disabled) continue
            val last = entry.lastPolledMs ?: return 0L
            val remaining = (last + intervalsMs.getValue(entry.command.tier)) - now
            if (remaining <= 0L) return 0L
            if (remaining < minWait) minWait = remaining
        }
        return if (minWait == Long.MAX_VALUE) 0L else minWait
    }

    fun resetDisabled() {
        disabled.clear()
        for (entry in entries) {
            entry.failures = 0
            entry.lastPolledMs = null
        }
    }

    /** Runs every command that is due and returns the decoded role values. */
    suspend fun runCycle(): Map<SignalRole, Double> {
        val now = clockMs()
        val due = entries
            .filter { it.command.key !in disabled }
            .filter { e -> e.lastPolledMs?.let { now - it >= intervalsMs.getValue(e.command.tier) } ?: true }
            .sortedBy { it.command.hdr }
        val values = LinkedHashMap<SignalRole, Double>()
        for (entry in due) {
            entry.lastPolledMs = clockMs()
            val result = client.request(entry.command)
            requests++
            windowRequests++
            when (result) {
                is ObdResult.Data -> {
                    entry.failures = 0
                    for (signal in entry.command.signals) {
                        val role = signal.role ?: continue
                        SignalCodec.decode(signal.fmt, result.bytes)?.let { values[role] = it }
                    }
                }
                is ObdResult.NoData, is ObdResult.Negative -> {
                    failures++
                    if (++entry.failures >= maxConsecutiveFailures) disabled += entry.command.key
                }
                is ObdResult.AdapterError -> failures++
            }
        }
        val elapsed = clockMs() - windowStartMs
        if (elapsed >= 1000) {
            requestsPerSecond = windowRequests * 1000.0 / elapsed
            windowStartMs = clockMs()
            windowRequests = 0
        }
        return values
    }
}

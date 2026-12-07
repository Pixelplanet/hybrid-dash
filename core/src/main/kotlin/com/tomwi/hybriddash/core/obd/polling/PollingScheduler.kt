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
 * Polls the enabled commands of a profile by tier.
 *
 * Keeps fast driving signals crisp by:
 * - ping-pong ordering `FAST` commands to start on the current ECU header (`lastHdr`) and skip an extra bus switch,
 * - emitting `onFastComplete` right after `FAST` commands finish so UI updates before slow/background tail work,
 * - pacing `MEDIUM`, `SLOW`, and 30s `BACKGROUND` commands to a small per-cycle budget so slow ECUs (e.g. TPMS 750:2A)
 *   never freeze live driving telemetry.
 */
class PollingScheduler(
    private val client: ElmClient,
    profile: VehicleProfile,
    private val clockMs: () -> Long,
    private val intervalsMs: Map<PollTier, Long> = mapOf(
        PollTier.FAST to 0L,
        PollTier.MEDIUM to 1_500L,
        PollTier.SLOW to 12_000L,
        PollTier.BACKGROUND to 30_000L,
    ),
    private val maxConsecutiveFailures: Int = 3,
    private val maxMediumPerCycle: Int = 2,
    private val maxSlowPerCycle: Int = 2,
    private val maxBackgroundPerCycle: Int = 1,
) {
    private class Entry(val command: ObdCommand, var lastPolledMs: Long? = null, var failures: Int = 0)

    private val entries = profile.commands.filter { it.enabled && it.tier in intervalsMs }.map(::Entry)
    private val disabled = linkedSetOf<String>()
    private var requests = 0L
    private var failures = 0L
    private var windowStartMs = clockMs()
    private var windowRequests = 0
    private var requestsPerSecond = 0.0
    private var lastHdr: String? = null
    private var preferBackgroundNext = false

    val stats: PollStats get() = PollStats(requests, failures, requestsPerSecond, disabled.toSet())

    val hasActiveCommands: Boolean get() = disabled.size < entries.size

    val hasActiveFastCommands: Boolean get() = entries.any { it.command.tier == PollTier.FAST && it.command.key !in disabled }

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
        preferBackgroundNext = false
        for (entry in entries) {
            entry.failures = 0
            entry.lastPolledMs = null
        }
    }

    private fun dueForTier(tier: PollTier, now: Long): List<Entry> {
        val interval = intervalsMs[tier] ?: return emptyList()
        return entries
            .filter { it.command.tier == tier && it.command.key !in disabled }
            .filter { e -> e.lastPolledMs?.let { now - it >= interval } ?: true }
    }

    private suspend fun pollEntry(entry: Entry, out: MutableMap<SignalRole, Double>) {
        val interval = intervalsMs.getValue(entry.command.tier)
        val startedNow = clockMs()
        lastHdr = entry.command.hdr
        val result = client.request(entry.command)
        requests++
        windowRequests++
        when (result) {
            is ObdResult.Data -> {
                entry.failures = 0
                entry.lastPolledMs = startedNow
                for (signal in entry.command.signals) {
                    val role = signal.role ?: continue
                    SignalCodec.decode(signal.fmt, result.bytes)?.let { out[role] = it }
                }
            }
            is ObdResult.NoData, is ObdResult.Negative -> {
                failures++
                if (++entry.failures >= maxConsecutiveFailures) {
                    disabled += entry.command.key
                } else {
                    // Retry unsupported/silent PIDs shortly (~1 s) instead of waiting a full 30 s background window
                    entry.lastPolledMs = startedNow - interval + NO_DATA_RETRY_MS
                }
            }
            is ObdResult.AdapterError -> {
                failures++
                entry.lastPolledMs = startedNow
            }
        }
    }

    /** Runs `FAST` commands plus a paced slice of `MEDIUM` and `SLOW`/`BACKGROUND` commands. */
    suspend fun runCycle(
        onFastComplete: (suspend (Map<SignalRole, Double>) -> Unit)? = null,
    ): Map<SignalRole, Double> {
        val fastNow = clockMs()
        val fastStartHdr = lastHdr
        val fastDue = dueForTier(PollTier.FAST, fastNow)
            .sortedWith(compareBy<Entry>({ if (fastStartHdr != null && it.command.hdr == fastStartHdr) 0 else 1 }, { it.command.hdr }))

        val fastValues = LinkedHashMap<SignalRole, Double>()
        for (entry in fastDue) {
            pollEntry(entry, fastValues)
        }
        val allValues = LinkedHashMap<SignalRole, Double>(fastValues)
        if (fastValues.isNotEmpty() && onFastComplete != null) {
            onFastComplete(fastValues)
        }

        val tailNow = clockMs()
        val medDue = dueForTier(PollTier.MEDIUM, tailNow)
            .sortedBy { it.lastPolledMs ?: Long.MIN_VALUE }
            .take(maxMediumPerCycle)
        val slowDue = dueForTier(PollTier.SLOW, tailNow)
            .sortedBy { it.lastPolledMs ?: Long.MIN_VALUE }
        val bgDue = dueForTier(PollTier.BACKGROUND, tailNow)
            .sortedBy { it.lastPolledMs ?: Long.MIN_VALUE }
        val lowTierDue = if (bgDue.isNotEmpty() && (slowDue.isEmpty() || preferBackgroundNext || bgDue.first().lastPolledMs == null)) {
            val chosenBg = bgDue.take(maxBackgroundPerCycle)
            preferBackgroundNext = false
            if (chosenBg.none { it.command.eax != null } && slowDue.isNotEmpty()) {
                chosenBg + slowDue.take(1)
            } else {
                chosenBg
            }
        } else {
            val chosenSlow = slowDue.take(maxSlowPerCycle)
            if (bgDue.isNotEmpty()) {
                preferBackgroundNext = true
            }
            chosenSlow
        }

        val tailStartHdr = lastHdr
        val tail = (medDue + lowTierDue)
            .sortedWith(compareBy<Entry>({ if (tailStartHdr != null && it.command.hdr == tailStartHdr) 0 else 1 }, { it.command.hdr }))
        for (entry in tail) {
            pollEntry(entry, allValues)
        }

        val elapsed = clockMs() - windowStartMs
        if (elapsed >= 1000) {
            requestsPerSecond = windowRequests * 1000.0 / elapsed
            windowStartMs = clockMs()
            windowRequests = 0
        }
        return allValues
    }

    private companion object {
        const val NO_DATA_RETRY_MS = 1_000L
    }
}

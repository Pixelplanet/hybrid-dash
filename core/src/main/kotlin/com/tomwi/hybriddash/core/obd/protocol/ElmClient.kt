package com.tomwi.hybriddash.core.obd.protocol

import com.tomwi.hybriddash.core.obd.signals.ObdCommand
import com.tomwi.hybriddash.core.obd.transport.ObdTransport

/** The only diagnostic services the app may ever put on the bus. Everything here is a pure read. */
object ObdSafety {
    val READ_ONLY_SERVICES = setOf("01", "09", "21", "22")
    private val pidPattern = Regex("[0-9A-F]{2}([0-9A-F]{2})?")

    fun requireReadOnly(service: String, pid: String) {
        require(service in READ_ONLY_SERVICES) { "Service $service is not on the read-only whitelist" }
        require(pidPattern.matches(pid)) { "Malformed PID '$pid'" }
    }
}

sealed interface ObdResult {
    /** [bytes] is the response data after the service and PID echo, the origin for OBDb `bix` offsets. */
    class Data(val bytes: ByteArray) : ObdResult
    data class Negative(val nrc: Int) : ObdResult
    data object NoData : ObdResult
    data class AdapterError(val message: String) : ObdResult
}

data class AdapterInfo(val elmId: String, val stnId: String?) {
    val isStn: Boolean get() = stnId != null
}

class ElmClient(private val transport: ObdTransport, private val timeoutMs: Long = 1000) {
    var adapter: AdapterInfo? = null
        private set
    private var header: String? = null

    suspend fun initialize(): AdapterInfo {
        header = null
        transport.exchange("ATZ", 3000)
        for (cmd in listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATSP6", "ATCAF1", "ATAT1", "ATST19")) at(cmd)
        val elm = at("ATI")
        val stn = at("STI").takeIf { it.startsWith("STN") }
        return AdapterInfo(elm, stn).also { adapter = it }
    }

    private suspend fun at(cmd: String): String =
        ElmResponseParser.lines(transport.exchange(cmd, timeoutMs)).lastOrNull().orEmpty()

    suspend fun request(command: ObdCommand): ObdResult = request(command.hdr, command.rax, command.service, command.pid)

    suspend fun request(hdr: String, rax: String, service: String, pid: String): ObdResult {
        ObdSafety.requireReadOnly(service, pid)
        if (hdr != header) {
            val ok = at("ATSH$hdr") == "OK" && at("ATCRA$rax") == "OK"
            header = if (ok) hdr else null
            if (!ok) return ObdResult.AdapterError("Could not address $hdr")
        }
        return when (val parsed = ElmResponseParser.parse(transport.exchange(service + pid, timeoutMs))) {
            ParsedResponse.NoData -> ObdResult.NoData
            is ParsedResponse.Error -> ObdResult.AdapterError(parsed.message)
            is ParsedResponse.Frames -> {
                val payload = parsed.payloads[rax] ?: return ObdResult.NoData
                val echo = ((service.toInt(16) + 0x40).toString(16) + pid).uppercase()
                val head = payload.take(echo.length / 2).joinToString("") { "%02X".format(it) }
                when {
                    payload.size >= 3 && payload[0] == 0x7F.toByte() -> ObdResult.Negative(payload[2].toInt() and 0xFF)
                    head == echo -> ObdResult.Data(payload.copyOfRange(echo.length / 2, payload.size))
                    else -> ObdResult.AdapterError("Unexpected response $head to $service$pid")
                }
            }
        }
    }
}

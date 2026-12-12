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

data class AdapterInfo(val elmId: String, val stnId: String?, val adapterVolts: String? = null) {
    val isStn: Boolean get() = stnId != null
}

class ElmClient(private val transport: ObdTransport, private val timeoutMs: Long = 1000) {
    var adapter: AdapterInfo? = null
        private set
    private var header: String? = null
    private var receiveFilter: String? = null
    private var extendedAddress: String? = null
    private var explicitFcKey: String? = null
    private var extendedTimeoutActive: Boolean = false
    private var fallbackAttempted: Boolean = false

    suspend fun initialize(): AdapterInfo {
        resetBusState()
        fallbackAttempted = false
        transport.exchange("ATZ", 3000)
        for (cmd in listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATSP6", "ATCAF1", "ATAT1", "ATST19")) {
            val resp = at(cmd)
            check(resp == "OK") { "$cmd failed: '$resp'" }
        }
        val elm = at("ATI")
        val stn = at("STI").takeIf { it.startsWith("STN") }
        val volts = at("ATRV").ifBlank { null }
        if (stn != null) {
            at("ATAT2")
            val fast = at("ATST08")
            check(fast == "OK") { "ATST08 failed: '$fast'" }
        }
        return AdapterInfo(elm, stn, volts).also { adapter = it }
    }

    private fun resetBusState() {
        header = null
        receiveFilter = null
        extendedAddress = null
        explicitFcKey = null
        extendedTimeoutActive = false
    }

    private suspend fun at(cmd: String): String =
        ElmResponseParser.lines(transport.exchange(cmd, timeoutMs)).lastOrNull().orEmpty()

    private suspend fun configureAddressing(
        hdr: String,
        rax: String,
        eax: String?,
        explicitFc: Boolean,
    ): Boolean {
        if (hdr != header) {
            if (at("ATSH$hdr") != "OK") {
                resetBusState()
                return false
            }
            header = hdr
        }
        if (eax != extendedAddress) {
            if (eax != null) {
                if (at("ATCEA$eax") != "OK") {
                    resetBusState()
                    return false
                }
                at("ATTA$eax")
                if (!extendedTimeoutActive) {
                    at("ATAT1")
                    at("ATST32")
                    extendedTimeoutActive = true
                }
            } else {
                if (at("ATCEA") != "OK") {
                    resetBusState()
                    return false
                }
                at("ATTAF1")
                if (extendedTimeoutActive) {
                    if (adapter?.isStn == true) {
                        at("ATAT2")
                        at("ATST08")
                    } else {
                        at("ATST19")
                    }
                    extendedTimeoutActive = false
                }
            }
            extendedAddress = eax
        }
        val targetFilter = if (hdr == "7DF") "" else rax
        if (targetFilter != receiveFilter) {
            val cmd = if (targetFilter.isEmpty()) "ATCRA" else "ATCRA$targetFilter"
            if (at(cmd) != "OK") {
                resetBusState()
                return false
            }
            receiveFilter = targetFilter
        }
        if (explicitFc) {
            val targetFcKey = "$hdr:${eax.orEmpty()}"
            if (explicitFcKey != targetFcKey) {
                val fcData = if (eax != null) "${eax}300000" else "300000"
                val ok = at("ATFCSH$hdr") == "OK" && at("ATFCSD$fcData") == "OK" && at("ATFCSM1") == "OK"
                if (!ok) {
                    explicitFcKey = null
                    return false
                }
                explicitFcKey = targetFcKey
            }
        } else if (explicitFcKey != null) {
            if (at("ATFCSM0") != "OK") {
                explicitFcKey = null
                return false
            }
            explicitFcKey = null
        }
        return true
    }

    suspend fun request(command: ObdCommand): ObdResult =
        request(command.hdr, command.rax, command.service, command.pid, command.eax, command.fcm1)

    suspend fun request(
        hdr: String,
        rax: String,
        service: String,
        pid: String,
        eax: String? = null,
        fcm1Hint: Boolean = false,
    ): ObdResult {
        ObdSafety.requireReadOnly(service, pid)
        var parsed = exchangeAndParse(hdr, rax, eax, service, pid, explicitFc = fcm1Hint)
        if (parsed is ParsedResponse.Error && parsed.message.contains("UNABLE TO CONNECT") && !fallbackAttempted) {
            fallbackAttempted = true
            if (at("ATSP0") == "OK") {
                at("ATDPN")
                resetBusState()
                parsed = exchangeAndParse(hdr, rax, eax, service, pid, explicitFc = fcm1Hint)
            }
        }
        if (!fcm1Hint && parsed is ParsedResponse.Error && parsed.message.startsWith("Truncated response")) {
            parsed = exchangeAndParse(hdr, rax, eax, service, pid, explicitFc = true)
        }
        return when (parsed) {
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

    private suspend fun exchangeAndParse(
        hdr: String,
        rax: String,
        eax: String?,
        service: String,
        pid: String,
        explicitFc: Boolean,
    ): ParsedResponse {
        if (!configureAddressing(hdr, rax, eax, explicitFc)) {
            return ParsedResponse.Error("Could not address $hdr")
        }
        return ElmResponseParser.parse(
            text = transport.exchange(service + pid, timeoutMs),
            extendedAddressing = eax != null,
        )
    }
}

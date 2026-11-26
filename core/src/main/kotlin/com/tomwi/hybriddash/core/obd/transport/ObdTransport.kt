package com.tomwi.hybriddash.core.obd.transport

/** A byte pipe to an ELM327/STN adapter. Bluetooth, BLE and the simulator all implement this. */
interface ObdTransport {
    val description: String

    suspend fun connect()

    /** Sends one adapter command and returns everything received up to the `>` prompt. */
    suspend fun exchange(command: String, timeoutMs: Long): String

    suspend fun close()
}

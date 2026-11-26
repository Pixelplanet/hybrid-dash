package com.tomwi.hybriddash.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.tomwi.hybriddash.core.obd.transport.ObdTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * Bluetooth Classic SPP RFCOMM transport for STN/ELM327 adapters (such as OBDLink LX).
 * Every I/O operation runs on [Dispatchers.IO] and unblocks cleanly when cancelled or closed.
 */
class BluetoothClassicTransport(
    private val context: Context,
    private val address: String,
    override val description: String = "OBDLink LX",
) : ObdTransport {
    @Volatile
    private var socket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    override suspend fun connect() {
        withContext(Dispatchers.IO) {
            if (!hasBluetoothConnectPermission(context)) {
                throw IOException("BLUETOOTH_CONNECT permission is missing")
            }
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw IOException("Bluetooth adapter unavailable")
            if (!adapter.isEnabled) {
                throw IOException("Bluetooth is disabled")
            }
            val device = try {
                adapter.getRemoteDevice(address)
            } catch (e: IllegalArgumentException) {
                throw IOException("Invalid Bluetooth address '$address'", e)
            }
            runCatching { if (adapter.isDiscovering) adapter.cancelDiscovery() }

            val rfcomm = try {
                device.createRfcommSocketToServiceRecord(SPP_UUID)
            } catch (e: SecurityException) {
                throw IOException("Bluetooth permission denied", e)
            }
            socket = rfcomm
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                runCatching { rfcomm.close() }
            }
            try {
                rfcomm.connect()
            } catch (e: CancellationException) {
                runCatching { rfcomm.close() }
                socket = null
                throw e
            } catch (e: SecurityException) {
                runCatching { rfcomm.close() }
                socket = null
                throw IOException("Bluetooth permission denied", e)
            } catch (e: IOException) {
                runCatching { rfcomm.close() }
                socket = null
                throw e
            } finally {
                cancelHandle?.dispose()
            }
        }
    }

    override suspend fun exchange(command: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        val active = socket ?: throw IOException("Bluetooth socket not connected")
        val input = active.inputStream
        val output = active.outputStream

        val drain = ByteArray(256)
        while (input.available() > 0) {
            val n = input.read(drain, 0, minOf(drain.size, input.available()))
            if (n <= 0) break
        }

        output.write((command + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()

        val response = StringBuilder()
        val buf = ByteArray(512)
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadlineNs) {
            currentCoroutineContext().ensureActive()
            val avail = input.available()
            if (avail > 0) {
                val read = input.read(buf, 0, minOf(buf.size, avail))
                if (read < 0) throw IOException("Bluetooth stream closed")
                if (read > 0) {
                    response.append(String(buf, 0, read, Charsets.US_ASCII))
                    if (response.indexOf('>') >= 0) {
                        return@withContext response.toString()
                    }
                }
            } else {
                delay(2)
            }
        }
        throw IOException("Timeout (${timeoutMs}ms) waiting for '>' after '$command'")
    }

    override suspend fun close() {
        withContext(Dispatchers.IO) {
            val existing = socket
            socket = null
            if (existing != null) {
                runCatching { existing.close() }
            }
        }
    }

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

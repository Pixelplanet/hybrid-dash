package com.tomwi.hybriddash.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.tomwi.hybriddash.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Lightweight two-tier (memory LruCache + app cacheDir) OpenStreetMap raster tile loader.
 * Fails gracefully to null when offline so the route vector layer always stays interactive.
 */
internal class OsmTileCache(
    context: Context,
    private val scope: CoroutineScope,
    private val onTileReady: () -> Unit,
) {
    private val mem = LruCache<TileKey, ImageBitmap>(96)
    private val diskDir = File(context.cacheDir, "osm_tiles").apply { mkdirs() }
    private val failed = HashSet<TileKey>()
    private val inFlight = HashMap<TileKey, Deferred<ImageBitmap?>>()
    private val mutex = Mutex()
    private val fetchLimiter = Semaphore(4)

    fun getCachedOrRequest(key: TileKey): ImageBitmap? {
        mem.get(key)?.let { return it }
        synchronized(failed) {
            if (key in failed) return null
        }
        synchronized(inFlight) {
            if (key in inFlight) return null
        }
        val job = scope.async(Dispatchers.IO) {
            loadTile(key)
        }
        synchronized(inFlight) {
            inFlight[key] = job
        }
        job.invokeOnCompletion {
            synchronized(inFlight) { inFlight.remove(key) }
            if (mem.get(key) != null) {
                onTileReady()
            }
        }
        return null
    }

    private suspend fun loadTile(key: TileKey): ImageBitmap? {
        val file = File(diskDir, "${key.z}_${key.x}_${key.y}.png")
        if (file.isFile && file.length() > 0L) {
            val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
            if (bmp != null) {
                mem.put(key, bmp)
                return bmp
            }
        }
        val bytes = fetchLimiter.withPermit {
            mutex.withLock { mem.get(key)?.let { return it } }
            runCatching {
                val url = URL("https://tile.openstreetmap.org/${key.z}/${key.x}/${key.y}.png")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty(
                        "User-Agent",
                        "HybridDash/${BuildConfig.VERSION_NAME} (+https://github.com/Pixelplanet/hybrid-dash)",
                    )
                }
                conn.useDisconnect {
                    if (conn.responseCode in 200..299) conn.inputStream.readBytes() else null
                }
            }.getOrNull()
        }
        if (bytes == null || bytes.isEmpty()) {
            synchronized(failed) { failed += key }
            return null
        }
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        if (bmp != null) {
            runCatching { file.writeBytes(bytes) }
            mem.put(key, bmp)
            return bmp
        }
        synchronized(failed) { failed += key }
        return null
    }
}

private inline fun <T> HttpURLConnection.useDisconnect(block: () -> T): T =
    try {
        block()
    } finally {
        disconnect()
    }

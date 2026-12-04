package com.tomwi.hybriddash.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class TripBundleEntry(
    val summary: TripSummary,
    val samples: List<TripSample>,
    val brakeEvents: List<RecordedBrakeEvent>,
)

/**
 * Pure Kotlin/JVM JSON serializer & deserializer for single trips and multi-trip backup bundles.
 * Uses `kotlinx.serialization.json` so unit tests run cleanly without Android mocks.
 */
object TripBackupCodec {
    private val prettyJson = Json { prettyPrint = true }

    fun encodeTripJson(entry: TripBundleEntry): String =
        prettyJson.encodeToString(JsonObject.serializer(), tripToJsonObject(entry))

    fun encodeBackupBundle(
        entries: List<TripBundleEntry>,
        exportedMs: Long = System.currentTimeMillis(),
    ): String {
        val root = buildJsonObject {
            put("schema", 1)
            put("exported_ms", exportedMs)
            putJsonArrayCompat("trips") {
                entries.forEach { add(tripToJsonObject(it)) }
            }
        }
        return prettyJson.encodeToString(JsonObject.serializer(), root)
    }

    fun decodeTripsFromJson(jsonText: String): List<TripBundleEntry> {
        val root = Json.parseToJsonElement(jsonText).jsonObject
        val tripsEl = root["trips"]
        return if (tripsEl is JsonArray) {
            tripsEl.map { parseTripObject(it.jsonObject) }
        } else {
            listOf(parseTripObject(root))
        }
    }

    private fun tripToJsonObject(entry: TripBundleEntry): JsonObject {
        val trip = entry.summary
        return buildJsonObject {
            put("id", trip.id)
            put("started_ms", trip.startedMs)
            putNullable("ended_ms", trip.endedMs)
            put("source", trip.source)
            put("distance_km", trip.distanceKm)
            put("fuel_l", trip.fuelL)
            putNullable("avg_l100", trip.avgL100)
            put("max_speed_kmh", trip.maxSpeedKmh)
            put("max_ice_kw", trip.maxIceKw)
            put("brake_events_count", trip.brakeEvents)
            putNullable("avg_regen_share", trip.avgRegenShare)
            put("regen_brake_wh", trip.regenBrakeWh)
            put("engine_charge_wh", trip.engineChargeWh)
            putNullable("avg_ice_eff_pct", trip.avgIceEffPct)
            putNullable("avg_hybrid_eff_pct", trip.avgHybridEffPct)
            putNullable("odometer_start_km", trip.odometerStartKm)
            putNullable("odometer_end_km", trip.odometerEndKm)
            putJsonArrayCompat("brake_events") {
                for (b in entry.brakeEvents) {
                    add(
                        buildJsonObject {
                            put("timestamp_ms", b.timestampMs)
                            put("start_speed_kmh", b.startSpeedKmh)
                            put("duration_ms", b.durationMs)
                            put("regen_share", b.regenShare)
                        },
                    )
                }
            }
            putJsonArrayCompat("samples") {
                for (s in entry.samples) {
                    add(
                        buildJsonObject {
                            put("t", s.timestampMs)
                            putNullable("speed_kmh", s.speedKmh)
                            putNullable("gps_speed_kmh", s.gpsSpeedKmh)
                            putNullable("gps_lat", s.gpsLat)
                            putNullable("gps_lon", s.gpsLon)
                            putNullable("gps_alt_m", s.gpsAltM)
                            putNullable("ice_rpm", s.iceRpm)
                            putNullable("ice_kw", s.iceKw)
                            putNullable("hv_kw", s.hvKw)
                            putNullable("soc_pct", s.socPct)
                            putNullable("bsfc", s.bsfc)
                            putNullable("ice_eff_pct", s.iceEffPct)
                            putNullable("hybrid_eff_pct", s.hybridEffPct)
                            putNullable("regen_brake_wh", s.regenBrakeWh)
                            putNullable("engine_charge_wh", s.engineChargeWh)
                            putNullable("coolant_c", s.coolantC)
                            putNullable("oil_c", s.oilC)
                            putNullable("catalyst_c", s.catalystC)
                            putNullable("warmup_stage", s.warmupStage)
                            putNullable("hv_max_c", s.hvMaxC)
                            putNullable("aux_v", s.auxV)
                            putNullable("aux_a", s.auxA)
                            put("brake", s.brake)
                            putNullable("fuel_level_l", s.fuelLevelL)
                            putNullable("fuel_level_raw_l", s.fuelLevelRawL)
                            putNullable("fuel_reliable", s.fuelReliable)
                            putNullable("lateral_g", s.lateralG)
                            putNullable("longitudinal_g", s.longitudinalG)
                            putNullable("hv_boost_vl_v", s.hvBoostVlV)
                            putNullable("hv_boost_vh_v", s.hvBoostVhV)
                            putNullable("ac_kw", s.acKw)
                            putNullable("ambient_c", s.ambientC)
                            putNullable("cabin_c", s.cabinC)
                            putNullable("hv_win_kw", s.hvWinKw)
                            putNullable("hv_wout_kw", s.hvWoutKw)
                            putNullable("hv_delta_v", s.hvDeltaV)
                            putNullable("hv_max_r_mohm", s.hvMaxRMOhm)
                            putNullable("hv_intake_c", s.hvIntakeC)
                            putNullable("hv_fan_pct", s.hvFanPct)
                            putNullable("tpms_p1_bar", s.tpmsP1Bar)
                            putNullable("tpms_p2_bar", s.tpmsP2Bar)
                            putNullable("tpms_p3_bar", s.tpmsP3Bar)
                            putNullable("tpms_p4_bar", s.tpmsP4Bar)
                            putNullable("tpms_t1_c", s.tpmsT1C)
                            putNullable("tpms_t2_c", s.tpmsT2C)
                            putNullable("tpms_t3_c", s.tpmsT3C)
                            putNullable("tpms_t4_c", s.tpmsT4C)
                        },
                    )
                }
            }
        }
    }

    private fun parseTripObject(obj: JsonObject): TripBundleEntry {
        val brakesArr = (obj["brake_events"] as? JsonArray)?.map { el ->
            val b = el.jsonObject
            RecordedBrakeEvent(
                timestampMs = b.long("timestamp_ms") ?: 0L,
                startSpeedKmh = b.dbl("start_speed_kmh") ?: 0.0,
                durationMs = b.long("duration_ms") ?: 0L,
                regenShare = b.dbl("regen_share") ?: 0.0,
            )
        }.orEmpty()
        val avgRegenFallback = if (brakesArr.isNotEmpty()) brakesArr.map { it.regenShare }.average() else null
        val summary = TripSummary(
            id = obj.long("id") ?: 0L,
            startedMs = obj.long("started_ms") ?: error("Missing started_ms in trip JSON"),
            endedMs = obj.long("ended_ms"),
            source = obj.str("source") ?: "Imported",
            distanceKm = obj.dbl("distance_km") ?: 0.0,
            fuelL = obj.dbl("fuel_l") ?: 0.0,
            avgL100 = obj.dbl("avg_l100"),
            maxSpeedKmh = obj.dbl("max_speed_kmh") ?: 0.0,
            maxIceKw = obj.dbl("max_ice_kw") ?: 0.0,
            brakeEvents = obj.int("brake_events_count") ?: brakesArr.size,
            avgRegenShare = obj.dbl("avg_regen_share") ?: avgRegenFallback,
            regenBrakeWh = obj.dbl("regen_brake_wh") ?: 0.0,
            engineChargeWh = obj.dbl("engine_charge_wh") ?: 0.0,
            avgIceEffPct = obj.dbl("avg_ice_eff_pct"),
            avgHybridEffPct = obj.dbl("avg_hybrid_eff_pct"),
            odometerStartKm = obj.dbl("odometer_start_km"),
            odometerEndKm = obj.dbl("odometer_end_km"),
        )
        val samples = (obj["samples"] as? JsonArray)?.map { el ->
            val s = el.jsonObject
            TripSample(
                timestampMs = s.long("t") ?: s.long("timestamp_ms") ?: 0L,
                speedKmh = s.dbl("speed_kmh"),
                iceRpm = s.dbl("ice_rpm"),
                iceKw = s.dbl("ice_kw"),
                hvKw = s.dbl("hv_kw"),
                socPct = s.dbl("soc_pct"),
                bsfc = s.dbl("bsfc"),
                coolantC = s.dbl("coolant_c"),
                oilC = s.dbl("oil_c"),
                hvMaxC = s.dbl("hv_max_c"),
                auxV = s.dbl("aux_v"),
                auxA = s.dbl("aux_a"),
                brake = s.str("brake") ?: "NONE",
                gpsLat = s.dbl("gps_lat"),
                gpsLon = s.dbl("gps_lon"),
                gpsAltM = s.dbl("gps_alt_m"),
                gpsSpeedKmh = s.dbl("gps_speed_kmh"),
                iceEffPct = s.dbl("ice_eff_pct"),
                hybridEffPct = s.dbl("hybrid_eff_pct"),
                regenBrakeWh = s.dbl("regen_brake_wh"),
                engineChargeWh = s.dbl("engine_charge_wh"),
                catalystC = s.dbl("catalyst_c"),
                warmupStage = s.str("warmup_stage"),
                fuelLevelL = s.dbl("fuel_level_l"),
                fuelLevelRawL = s.dbl("fuel_level_raw_l"),
                fuelReliable = s.bool("fuel_reliable"),
                lateralG = s.dbl("lateral_g"),
                longitudinalG = s.dbl("longitudinal_g"),
                hvBoostVlV = s.dbl("hv_boost_vl_v"),
                hvBoostVhV = s.dbl("hv_boost_vh_v"),
                acKw = s.dbl("ac_kw"),
                ambientC = s.dbl("ambient_c"),
                cabinC = s.dbl("cabin_c"),
                hvWinKw = s.dbl("hv_win_kw"),
                hvWoutKw = s.dbl("hv_wout_kw"),
                hvDeltaV = s.dbl("hv_delta_v"),
                hvMaxRMOhm = s.dbl("hv_max_r_mohm"),
                hvIntakeC = s.dbl("hv_intake_c"),
                hvFanPct = s.dbl("hv_fan_pct"),
                tpmsP1Bar = s.dbl("tpms_p1_bar"),
                tpmsP2Bar = s.dbl("tpms_p2_bar"),
                tpmsP3Bar = s.dbl("tpms_p3_bar"),
                tpmsP4Bar = s.dbl("tpms_p4_bar"),
                tpmsT1C = s.dbl("tpms_t1_c"),
                tpmsT2C = s.dbl("tpms_t2_c"),
                tpmsT3C = s.dbl("tpms_t3_c"),
                tpmsT4C = s.dbl("tpms_t4_c"),
            )
        }.orEmpty()
        return TripBundleEntry(summary = summary, samples = samples, brakeEvents = brakesArr)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullable(key: String, value: Double?) {
        if (value != null && value.isFinite()) put(key, value) else put(key, JsonNull)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullable(key: String, value: Long?) {
        if (value != null) put(key, value) else put(key, JsonNull)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullable(key: String, value: String?) {
        if (value != null) put(key, value) else put(key, JsonNull)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullable(key: String, value: Boolean?) {
        if (value != null) put(key, value) else put(key, JsonNull)
    }

    private inline fun kotlinx.serialization.json.JsonObjectBuilder.putJsonArrayCompat(
        key: String,
        builder: MutableList<JsonElement>.() -> Unit,
    ) {
        val list = mutableListOf<JsonElement>().apply(builder)
        put(key, JsonArray(list))
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.dbl(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}

/**
 * Persists trip backups into Android's shared `Documents/HybridDash/` folder via MediaStore on API 29+
 * so recordings survive app uninstalls and are immediately accessible in the Files app / over USB.
 */
object TripBackupStore {
    const val SUBFOLDER = "HybridDash"
    const val ALL_TRIPS_FILE = "hybriddash-all-trips-backup.json"

    fun saveBackupFile(
        context: Context,
        fileName: String,
        mimeType: String,
        content: String,
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = MediaStore.Files.getContentUri("external")
            val relPath = "${Environment.DIRECTORY_DOCUMENTS}/$SUBFOLDER/"

            // Remove any existing file with the same name so rolling backups overwrite cleanly.
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf(fileName, "$relPath%"),
                null,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext() && idCol >= 0) {
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol))
                    runCatching { resolver.delete(uri, null, null) }
                }
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                val doneValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, doneValues, null, null)
                return "$relPath$fileName"
            }
        }

        val fallbackDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir,
            SUBFOLDER,
        ).apply { mkdirs() }
        val target = File(fallbackDir, fileName)
        target.writeText(content, Charsets.UTF_8)
        return target.absolutePath
    }

    fun writeShareBackupFile(context: Context, jsonText: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        return File(dir, ALL_TRIPS_FILE).apply { writeText(jsonText, Charsets.UTF_8) }
    }
}

package com.tomwi.hybriddash.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TripSummary(
    val id: Long,
    val startedMs: Long,
    val endedMs: Long?,
    val source: String,
    val distanceKm: Double,
    val fuelL: Double,
    val avgL100: Double?,
    val maxSpeedKmh: Double,
    val maxIceKw: Double,
    val brakeEvents: Int,
    val avgRegenShare: Double?,
    val regenBrakeWh: Double = 0.0,
    val engineChargeWh: Double = 0.0,
    val avgIceEffPct: Double? = null,
    val avgHybridEffPct: Double? = null,
)

data class TripSample(
    val timestampMs: Long,
    val speedKmh: Double?,
    val iceRpm: Double?,
    val iceKw: Double?,
    val hvKw: Double?,
    val socPct: Double?,
    val bsfc: Double?,
    val coolantC: Double?,
    val oilC: Double?,
    val hvMaxC: Double?,
    val auxV: Double?,
    val auxA: Double?,
    val brake: String,
    val gpsLat: Double? = null,
    val gpsLon: Double? = null,
    val gpsAltM: Double? = null,
    val gpsSpeedKmh: Double? = null,
    val iceEffPct: Double? = null,
    val hybridEffPct: Double? = null,
    val regenBrakeWh: Double? = null,
    val engineChargeWh: Double? = null,
    val catalystC: Double? = null,
    val warmupStage: String? = null,
    val fuelLevelL: Double? = null,
    val fuelLevelRawL: Double? = null,
    val fuelReliable: Boolean? = null,
    val lateralG: Double? = null,
    val longitudinalG: Double? = null,
    val hvBoostVlV: Double? = null,
    val hvBoostVhV: Double? = null,
    val acKw: Double? = null,
    val ambientC: Double? = null,
    val cabinC: Double? = null,
    val hvWinKw: Double? = null,
    val hvWoutKw: Double? = null,
    val hvDeltaV: Double? = null,
    val hvMaxRMOhm: Double? = null,
    val hvIntakeC: Double? = null,
    val hvFanPct: Double? = null,
)

data class RecordedBrakeEvent(
    val timestampMs: Long,
    val startSpeedKmh: Double,
    val durationMs: Long,
    val regenShare: Double,
)

/** SQLite trip, telemetry sample, GPS track, and brake-event store with CSV/JSON export. */
class TripDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE trips (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                started_ms INTEGER NOT NULL,
                ended_ms INTEGER,
                source TEXT NOT NULL,
                distance_km REAL NOT NULL DEFAULT 0,
                fuel_l REAL NOT NULL DEFAULT 0,
                avg_l100 REAL,
                max_speed_kmh REAL NOT NULL DEFAULT 0,
                max_ice_kw REAL NOT NULL DEFAULT 0,
                brake_events INTEGER NOT NULL DEFAULT 0,
                avg_regen_share REAL,
                regen_brake_wh REAL NOT NULL DEFAULT 0,
                engine_charge_wh REAL NOT NULL DEFAULT 0,
                avg_ice_eff_pct REAL,
                avg_hybrid_eff_pct REAL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE samples (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                trip_id INTEGER NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
                timestamp_ms INTEGER NOT NULL,
                speed_kmh REAL,
                ice_rpm REAL,
                ice_kw REAL,
                hv_kw REAL,
                soc_pct REAL,
                bsfc REAL,
                coolant_c REAL,
                oil_c REAL,
                hv_max_c REAL,
                aux_v REAL,
                aux_a REAL,
                brake TEXT NOT NULL,
                gps_lat REAL,
                gps_lon REAL,
                gps_alt_m REAL,
                gps_speed_kmh REAL,
                ice_eff_pct REAL,
                hybrid_eff_pct REAL,
                regen_brake_wh REAL,
                engine_charge_wh REAL,
                catalyst_c REAL,
                warmup_stage TEXT,
                fuel_level_l REAL,
                fuel_level_raw_l REAL,
                fuel_reliable INTEGER,
                lateral_g REAL,
                longitudinal_g REAL,
                hv_boost_vl_v REAL,
                hv_boost_vh_v REAL,
                ac_kw REAL,
                ambient_c REAL,
                cabin_c REAL,
                hv_win_kw REAL,
                hv_wout_kw REAL,
                hv_delta_v REAL,
                hv_max_r_mohm REAL,
                hv_intake_c REAL,
                hv_fan_pct REAL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_samples_trip ON samples(trip_id, timestamp_ms)")
        db.execSQL(
            """
            CREATE TABLE brake_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                trip_id INTEGER NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
                timestamp_ms INTEGER NOT NULL,
                start_speed_kmh REAL NOT NULL,
                duration_ms INTEGER NOT NULL,
                regen_share REAL NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_brakes_trip ON brake_events(trip_id, timestamp_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE trips ADD COLUMN regen_brake_wh REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE trips ADD COLUMN engine_charge_wh REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE trips ADD COLUMN avg_ice_eff_pct REAL")
            db.execSQL("ALTER TABLE trips ADD COLUMN avg_hybrid_eff_pct REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN gps_lat REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN gps_lon REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN gps_alt_m REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN gps_speed_kmh REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN ice_eff_pct REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hybrid_eff_pct REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN regen_brake_wh REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN engine_charge_wh REAL")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE samples ADD COLUMN catalyst_c REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN warmup_stage TEXT")
            db.execSQL("ALTER TABLE samples ADD COLUMN fuel_level_l REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN fuel_level_raw_l REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN fuel_reliable INTEGER")
            db.execSQL("ALTER TABLE samples ADD COLUMN lateral_g REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN longitudinal_g REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_boost_vl_v REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_boost_vh_v REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN ac_kw REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN ambient_c REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN cabin_c REAL")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_win_kw REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_wout_kw REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_delta_v REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_max_r_mohm REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_intake_c REAL")
            db.execSQL("ALTER TABLE samples ADD COLUMN hv_fan_pct REAL")
        }
    }

    fun startTrip(source: String, startedMs: Long): Long {
        val values = ContentValues().apply {
            put("started_ms", startedMs)
            put("source", source)
        }
        return writableDatabase.insertOrThrow("trips", null, values)
    }

    fun insertSample(tripId: Long, sample: TripSample) {
        val values = ContentValues().apply {
            put("trip_id", tripId)
            put("timestamp_ms", sample.timestampMs)
            putNullable("speed_kmh", sample.speedKmh)
            putNullable("ice_rpm", sample.iceRpm)
            putNullable("ice_kw", sample.iceKw)
            putNullable("hv_kw", sample.hvKw)
            putNullable("soc_pct", sample.socPct)
            putNullable("bsfc", sample.bsfc)
            putNullable("coolant_c", sample.coolantC)
            putNullable("oil_c", sample.oilC)
            putNullable("hv_max_c", sample.hvMaxC)
            putNullable("aux_v", sample.auxV)
            putNullable("aux_a", sample.auxA)
            put("brake", sample.brake)
            putNullable("gps_lat", sample.gpsLat)
            putNullable("gps_lon", sample.gpsLon)
            putNullable("gps_alt_m", sample.gpsAltM)
            putNullable("gps_speed_kmh", sample.gpsSpeedKmh)
            putNullable("ice_eff_pct", sample.iceEffPct)
            putNullable("hybrid_eff_pct", sample.hybridEffPct)
            putNullable("regen_brake_wh", sample.regenBrakeWh)
            putNullable("engine_charge_wh", sample.engineChargeWh)
            putNullable("catalyst_c", sample.catalystC)
            if (sample.warmupStage != null) put("warmup_stage", sample.warmupStage) else putNull("warmup_stage")
            putNullable("fuel_level_l", sample.fuelLevelL)
            putNullable("fuel_level_raw_l", sample.fuelLevelRawL)
            if (sample.fuelReliable != null) put("fuel_reliable", if (sample.fuelReliable) 1 else 0) else putNull("fuel_reliable")
            putNullable("lateral_g", sample.lateralG)
            putNullable("longitudinal_g", sample.longitudinalG)
            putNullable("hv_boost_vl_v", sample.hvBoostVlV)
            putNullable("hv_boost_vh_v", sample.hvBoostVhV)
            putNullable("ac_kw", sample.acKw)
            putNullable("ambient_c", sample.ambientC)
            putNullable("cabin_c", sample.cabinC)
            putNullable("hv_win_kw", sample.hvWinKw)
            putNullable("hv_wout_kw", sample.hvWoutKw)
            putNullable("hv_delta_v", sample.hvDeltaV)
            putNullable("hv_max_r_mohm", sample.hvMaxRMOhm)
            putNullable("hv_intake_c", sample.hvIntakeC)
            putNullable("hv_fan_pct", sample.hvFanPct)
        }
        writableDatabase.insertOrThrow("samples", null, values)
    }

    fun insertBrakeEvent(tripId: Long, event: RecordedBrakeEvent) {
        val values = ContentValues().apply {
            put("trip_id", tripId)
            put("timestamp_ms", event.timestampMs)
            put("start_speed_kmh", event.startSpeedKmh)
            put("duration_ms", event.durationMs)
            put("regen_share", event.regenShare)
        }
        writableDatabase.insertOrThrow("brake_events", null, values)
    }

    fun updateTripTotals(
        tripId: Long,
        endedMs: Long?,
        distanceKm: Double,
        fuelL: Double,
        avgL100: Double?,
        maxSpeedKmh: Double,
        maxIceKw: Double,
        brakeEvents: Int,
        avgRegenShare: Double?,
        regenBrakeWh: Double = 0.0,
        engineChargeWh: Double = 0.0,
        avgIceEffPct: Double? = null,
        avgHybridEffPct: Double? = null,
    ) {
        val values = ContentValues().apply {
            if (endedMs != null) put("ended_ms", endedMs) else putNull("ended_ms")
            put("distance_km", distanceKm)
            put("fuel_l", fuelL)
            putNullable("avg_l100", avgL100)
            put("max_speed_kmh", maxSpeedKmh)
            put("max_ice_kw", maxIceKw)
            put("brake_events", brakeEvents)
            putNullable("avg_regen_share", avgRegenShare)
            put("regen_brake_wh", regenBrakeWh)
            put("engine_charge_wh", engineChargeWh)
            putNullable("avg_ice_eff_pct", avgIceEffPct)
            putNullable("avg_hybrid_eff_pct", avgHybridEffPct)
        }
        writableDatabase.update("trips", values, "id = ?", arrayOf(tripId.toString()))
    }

    fun listTrips(): List<TripSummary> {
        val out = mutableListOf<TripSummary>()
        readableDatabase.rawQuery(
            """
            SELECT id, started_ms, ended_ms, source, distance_km, fuel_l, avg_l100,
                   max_speed_kmh, max_ice_kw, brake_events, avg_regen_share,
                   regen_brake_wh, engine_charge_wh, avg_ice_eff_pct, avg_hybrid_eff_pct
            FROM trips
            ORDER BY started_ms DESC, id DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out += TripSummary(
                    id = c.getLong(0),
                    startedMs = c.getLong(1),
                    endedMs = if (c.isNull(2)) null else c.getLong(2),
                    source = c.getString(3),
                    distanceKm = c.getDouble(4),
                    fuelL = c.getDouble(5),
                    avgL100 = c.optDouble(6),
                    maxSpeedKmh = c.getDouble(7),
                    maxIceKw = c.getDouble(8),
                    brakeEvents = c.getInt(9),
                    avgRegenShare = c.optDouble(10),
                    regenBrakeWh = c.getDouble(11),
                    engineChargeWh = c.getDouble(12),
                    avgIceEffPct = c.optDouble(13),
                    avgHybridEffPct = c.optDouble(14),
                )
            }
        }
        return out
    }

    fun getSamples(tripId: Long): List<TripSample> {
        val out = mutableListOf<TripSample>()
        readableDatabase.rawQuery(
            """
            SELECT timestamp_ms, speed_kmh, ice_rpm, ice_kw, hv_kw, soc_pct, bsfc,
                   coolant_c, oil_c, hv_max_c, aux_v, aux_a, brake,
                   gps_lat, gps_lon, gps_alt_m, gps_speed_kmh,
                   ice_eff_pct, hybrid_eff_pct, regen_brake_wh, engine_charge_wh,
                   catalyst_c, warmup_stage, fuel_level_l, fuel_level_raw_l, fuel_reliable,
                   lateral_g, longitudinal_g, hv_boost_vl_v, hv_boost_vh_v,
                   ac_kw, ambient_c, cabin_c,
                   hv_win_kw, hv_wout_kw, hv_delta_v, hv_max_r_mohm, hv_intake_c, hv_fan_pct
            FROM samples
            WHERE trip_id = ?
            ORDER BY timestamp_ms ASC, id ASC
            """.trimIndent(),
            arrayOf(tripId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += TripSample(
                    timestampMs = c.getLong(0),
                    speedKmh = c.optDouble(1),
                    iceRpm = c.optDouble(2),
                    iceKw = c.optDouble(3),
                    hvKw = c.optDouble(4),
                    socPct = c.optDouble(5),
                    bsfc = c.optDouble(6),
                    coolantC = c.optDouble(7),
                    oilC = c.optDouble(8),
                    hvMaxC = c.optDouble(9),
                    auxV = c.optDouble(10),
                    auxA = c.optDouble(11),
                    brake = c.getString(12),
                    gpsLat = c.optDouble(13),
                    gpsLon = c.optDouble(14),
                    gpsAltM = c.optDouble(15),
                    gpsSpeedKmh = c.optDouble(16),
                    iceEffPct = c.optDouble(17),
                    hybridEffPct = c.optDouble(18),
                    regenBrakeWh = c.optDouble(19),
                    engineChargeWh = c.optDouble(20),
                    catalystC = c.optDouble(21),
                    warmupStage = if (c.isNull(22)) null else c.getString(22),
                    fuelLevelL = c.optDouble(23),
                    fuelLevelRawL = c.optDouble(24),
                    fuelReliable = if (c.isNull(25)) null else c.getInt(25) != 0,
                    lateralG = c.optDouble(26),
                    longitudinalG = c.optDouble(27),
                    hvBoostVlV = c.optDouble(28),
                    hvBoostVhV = c.optDouble(29),
                    acKw = c.optDouble(30),
                    ambientC = c.optDouble(31),
                    cabinC = c.optDouble(32),
                    hvWinKw = c.optDouble(33),
                    hvWoutKw = c.optDouble(34),
                    hvDeltaV = c.optDouble(35),
                    hvMaxRMOhm = c.optDouble(36),
                    hvIntakeC = c.optDouble(37),
                    hvFanPct = c.optDouble(38),
                )
            }
        }
        return out
    }

    fun getBrakeEvents(tripId: Long): List<RecordedBrakeEvent> {
        val out = mutableListOf<RecordedBrakeEvent>()
        readableDatabase.rawQuery(
            """
            SELECT timestamp_ms, start_speed_kmh, duration_ms, regen_share
            FROM brake_events
            WHERE trip_id = ?
            ORDER BY timestamp_ms ASC, id ASC
            """.trimIndent(),
            arrayOf(tripId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += RecordedBrakeEvent(
                    timestampMs = c.getLong(0),
                    startSpeedKmh = c.getDouble(1),
                    durationMs = c.getLong(2),
                    regenShare = c.getDouble(3),
                )
            }
        }
        return out
    }

    fun deleteTrip(tripId: Long) {
        writableDatabase.delete("trips", "id = ?", arrayOf(tripId.toString()))
    }

    fun exportTripCsv(context: Context, tripId: Long): File {
        val trip = listTrips().firstOrNull { it.id == tripId } ?: error("Trip $tripId not found")
        val samples = getSamples(tripId)
        val file = exportFile(context, trip, "csv")
        file.bufferedWriter().use { w ->
            w.appendLine(
                "timestamp_ms,speed_kmh,gps_speed_kmh,gps_lat,gps_lon,gps_alt_m," +
                    "ice_rpm,ice_kw,hv_kw,soc_pct,bsfc_gkwh,ice_eff_pct,hybrid_eff_pct," +
                    "regen_brake_wh,engine_charge_wh,coolant_c,oil_c,catalyst_c,warmup_stage," +
                    "hv_max_c,aux_v,aux_a,brake,fuel_level_l,fuel_level_raw_l,fuel_reliable," +
                    "lateral_g,longitudinal_g,hv_boost_vl_v,hv_boost_vh_v,ac_kw,ambient_c,cabin_c," +
                    "hv_win_kw,hv_wout_kw,hv_delta_v,hv_max_r_mohm,hv_intake_c,hv_fan_pct",
            )
            for (s in samples) {
                w.appendLine(
                    listOf(
                        s.timestampMs.toString(),
                        s.speedKmh.csvStr(),
                        s.gpsSpeedKmh.csvStr(),
                        s.gpsLat.csvCoord(),
                        s.gpsLon.csvCoord(),
                        s.gpsAltM.csvStr(),
                        s.iceRpm.csvStr(),
                        s.iceKw.csvStr(),
                        s.hvKw.csvStr(),
                        s.socPct.csvStr(),
                        s.bsfc.csvStr(),
                        s.iceEffPct.csvStr(),
                        s.hybridEffPct.csvStr(),
                        s.regenBrakeWh.csvStr(),
                        s.engineChargeWh.csvStr(),
                        s.coolantC.csvStr(),
                        s.oilC.csvStr(),
                        s.catalystC.csvStr(),
                        s.warmupStage ?: "",
                        s.hvMaxC.csvStr(),
                        s.auxV.csvStr(),
                        s.auxA.csvStr(),
                        s.brake,
                        s.fuelLevelL.csvStr(),
                        s.fuelLevelRawL.csvStr(),
                        when (s.fuelReliable) {
                            true -> "1"
                            false -> "0"
                            null -> ""
                        },
                        s.lateralG.csvStr(),
                        s.longitudinalG.csvStr(),
                        s.hvBoostVlV.csvStr(),
                        s.hvBoostVhV.csvStr(),
                        s.acKw.csvStr(),
                        s.ambientC.csvStr(),
                        s.cabinC.csvStr(),
                        s.hvWinKw.csvStr(),
                        s.hvWoutKw.csvStr(),
                        s.hvDeltaV.csvStr(),
                        s.hvMaxRMOhm.csvStr(),
                        s.hvIntakeC.csvStr(),
                        s.hvFanPct.csvStr(),
                    ).joinToString(","),
                )
            }
        }
        return file
    }

    fun exportTripJson(context: Context, tripId: Long): File {
        val trip = listTrips().firstOrNull { it.id == tripId } ?: error("Trip $tripId not found")
        val samples = getSamples(tripId)
        val brakes = getBrakeEvents(tripId)
        val root = JSONObject().apply {
            put("id", trip.id)
            put("started_ms", trip.startedMs)
            put("ended_ms", trip.endedMs ?: JSONObject.NULL)
            put("source", trip.source)
            put("distance_km", trip.distanceKm)
            put("fuel_l", trip.fuelL)
            put("avg_l100", trip.avgL100 ?: JSONObject.NULL)
            put("max_speed_kmh", trip.maxSpeedKmh)
            put("max_ice_kw", trip.maxIceKw)
            put("regen_brake_wh", trip.regenBrakeWh)
            put("engine_charge_wh", trip.engineChargeWh)
            put("avg_ice_eff_pct", trip.avgIceEffPct ?: JSONObject.NULL)
            put("avg_hybrid_eff_pct", trip.avgHybridEffPct ?: JSONObject.NULL)
            put("brake_events", JSONArray().apply {
                for (b in brakes) {
                    put(
                        JSONObject().apply {
                            put("timestamp_ms", b.timestampMs)
                            put("start_speed_kmh", b.startSpeedKmh)
                            put("duration_ms", b.durationMs)
                            put("regen_share", b.regenShare)
                        },
                    )
                }
            })
            put("samples", JSONArray().apply {
                for (s in samples) {
                    put(
                        JSONObject().apply {
                            put("t", s.timestampMs)
                            put("speed_kmh", s.speedKmh ?: JSONObject.NULL)
                            put("gps_speed_kmh", s.gpsSpeedKmh ?: JSONObject.NULL)
                            put("gps_lat", s.gpsLat ?: JSONObject.NULL)
                            put("gps_lon", s.gpsLon ?: JSONObject.NULL)
                            put("gps_alt_m", s.gpsAltM ?: JSONObject.NULL)
                            put("ice_rpm", s.iceRpm ?: JSONObject.NULL)
                            put("ice_kw", s.iceKw ?: JSONObject.NULL)
                            put("hv_kw", s.hvKw ?: JSONObject.NULL)
                            put("soc_pct", s.socPct ?: JSONObject.NULL)
                            put("bsfc", s.bsfc ?: JSONObject.NULL)
                            put("ice_eff_pct", s.iceEffPct ?: JSONObject.NULL)
                            put("hybrid_eff_pct", s.hybridEffPct ?: JSONObject.NULL)
                            put("regen_brake_wh", s.regenBrakeWh ?: JSONObject.NULL)
                            put("engine_charge_wh", s.engineChargeWh ?: JSONObject.NULL)
                            put("coolant_c", s.coolantC ?: JSONObject.NULL)
                            put("oil_c", s.oilC ?: JSONObject.NULL)
                            put("catalyst_c", s.catalystC ?: JSONObject.NULL)
                            put("warmup_stage", s.warmupStage ?: JSONObject.NULL)
                            put("hv_max_c", s.hvMaxC ?: JSONObject.NULL)
                            put("aux_v", s.auxV ?: JSONObject.NULL)
                            put("aux_a", s.auxA ?: JSONObject.NULL)
                            put("brake", s.brake)
                            put("fuel_level_l", s.fuelLevelL ?: JSONObject.NULL)
                            put("fuel_level_raw_l", s.fuelLevelRawL ?: JSONObject.NULL)
                            put("fuel_reliable", s.fuelReliable ?: JSONObject.NULL)
                            put("lateral_g", s.lateralG ?: JSONObject.NULL)
                            put("longitudinal_g", s.longitudinalG ?: JSONObject.NULL)
                            put("hv_boost_vl_v", s.hvBoostVlV ?: JSONObject.NULL)
                            put("hv_boost_vh_v", s.hvBoostVhV ?: JSONObject.NULL)
                            put("ac_kw", s.acKw ?: JSONObject.NULL)
                            put("ambient_c", s.ambientC ?: JSONObject.NULL)
                            put("cabin_c", s.cabinC ?: JSONObject.NULL)
                            put("hv_win_kw", s.hvWinKw ?: JSONObject.NULL)
                            put("hv_wout_kw", s.hvWoutKw ?: JSONObject.NULL)
                            put("hv_delta_v", s.hvDeltaV ?: JSONObject.NULL)
                            put("hv_max_r_mohm", s.hvMaxRMOhm ?: JSONObject.NULL)
                            put("hv_intake_c", s.hvIntakeC ?: JSONObject.NULL)
                            put("hv_fan_pct", s.hvFanPct ?: JSONObject.NULL)
                        },
                    )
                }
            })
        }
        val file = exportFile(context, trip, "json")
        file.writeText(root.toString(2))
        return file
    }

    private fun exportFile(context: Context, trip: TripSummary, ext: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(trip.startedMs))
        return File(dir, "hybriddash-trip-${trip.id}-$stamp.$ext")
    }

    private fun ContentValues.putNullable(key: String, value: Double?) {
        if (value != null) put(key, value) else putNull(key)
    }

    private fun android.database.Cursor.optDouble(col: Int): Double? =
        if (isNull(col)) null else getDouble(col)

    private fun Double?.csvStr(): String =
        if (this == null) "" else String.format(Locale.US, "%.3f", this)

    private fun Double?.csvCoord(): String =
        if (this == null) "" else String.format(Locale.US, "%.6f", this)

    private companion object {
        const val DB_NAME = "hybriddash_trips.db"
        const val DB_VERSION = 4
    }
}

package com.tomwi.hybriddash.core.obd.signals

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a decoded signal means to the app. Several commands may provide the same role. */
enum class SignalRole {
    ICE_RPM, SPEED_KMH, ICE_TORQUE_PCT, ICE_TORQUE_REF_NM, ICE_TORQUE_NM,
    FUEL_RATE_GS, MAF_GS,
    HV_VOLTAGE, HV_CURRENT, HV_SOC,
    ACCEL_PEDAL, MG2_RPM, MG2_TORQUE_NM,
    BRAKE_PRESSURE_V, BRAKE_SLA_MA, BRAKE_SLR_MA, REGEN_TORQUE_NM, REGEN_COOPERATION, STOP_LIGHT,
    LATERAL_G, LONGITUDINAL_G,
    COOLANT_C, CATALYST_C, AMBIENT_C, OIL_C, OIL_PRESSURE_KPA, CABIN_C,
    HV_TEMP_MAX_C, HV_TEMP_MIN_C, HV_TEMP_1_C, HV_TEMP_2_C, HV_TEMP_3_C, HV_FAN_PCT, HV_INTAKE_C,
    HV_WIN_KW, HV_WOUT_KW,
    HV_BLK_MIN_IDX, HV_BLK_MAX_IDX, HV_BLK_MIN_V, HV_BLK_MAX_V,
    HV_BLK_V_1, HV_BLK_V_2, HV_BLK_V_3, HV_BLK_V_4, HV_BLK_V_5,
    HV_BLK_V_6, HV_BLK_V_7, HV_BLK_V_8, HV_BLK_V_9, HV_BLK_V_10,
    HV_BLK_R_1, HV_BLK_R_2, HV_BLK_R_3, HV_BLK_R_4, HV_BLK_R_5,
    HV_BLK_R_6, HV_BLK_R_7, HV_BLK_R_8, HV_BLK_R_9, HV_BLK_R_10,
    INV_GEN_C, INV_MOTOR_C, BOOST_CONV_C, INV_COOLANT_C, TRANSAXLE_OIL_C,
    HV_BOOST_VL_V, HV_BOOST_VH_V,
    AC_KW, AUX_V, AUX_CURRENT_A, AUX_TEMP_C, READY_STATE, FUEL_LEVEL_L,
    ODOMETER_KM, SHIFT_GEAR, HV_SOC_MAX, HV_SOC_MIN,
    AUX_CAPACITY_AH, AUX_AH_IN, AUX_AH_OUT, READY_HOURS,
    TPMS_PRESSURE_1_BAR, TPMS_PRESSURE_2_BAR, TPMS_PRESSURE_3_BAR, TPMS_PRESSURE_4_BAR,
    TPMS_TEMP_1_C, TPMS_TEMP_2_C, TPMS_TEMP_3_C, TPMS_TEMP_4_C,
    TPMS_THRESHOLD_1_BAR, TPMS_THRESHOLD_2_BAR, TPMS_THRESHOLD_3_BAR, TPMS_THRESHOLD_4_BAR,
    YAW_RATE_DPS, STEER_ANGLE_DEG,
    KNOCK_LEARNED_DEG, KNOCK_FEEDBACK_DEG,
    MISFIRE_TOTAL, MISFIRE_CYL_1, MISFIRE_CYL_2, MISFIRE_CYL_3, MISFIRE_CYL_4,
    WHEEL_SPEED_FL_KMH, WHEEL_SPEED_FR_KMH, WHEEL_SPEED_RL_KMH, WHEEL_SPEED_RR_KMH,
    EWP_TARGET_RPM, EWP_ACTUAL_RPM, RAD_FAN_DUTY_PCT,
    HFP_TARGET_KPA, HFP_ACTUAL_KPA, LFP_KPA,
    VVT_INTAKE_DEG, VVT_EXHAUST_DEG,
    GPF_DIFF_P_KPA, CATALYST_B1S2_C, DIST_SINCE_12V_RESET_KM,
    HVAC_BLOWER_LEVEL, HVAC_COMP_RPM, HVAC_EVAP_C,
}

@Serializable
enum class PollTier {
    @SerialName("fast") FAST,
    @SerialName("medium") MEDIUM,
    @SerialName("slow") SLOW,
    @SerialName("background") BACKGROUND,
    @SerialName("ondemand") ON_DEMAND,
}

@Serializable
enum class Confidence {
    @SerialName("verified_2022") VERIFIED_2022,
    @SerialName("sibling_tested") SIBLING_TESTED,
    @SerialName("unverified") UNVERIFIED,
}

/** OBDb v3 `fmt`: `value = raw * mul / div + add`, `bix` counted from the first byte after the PID echo. */
@Serializable
data class SignalFormat(
    val bix: Int = 0,
    val len: Int,
    val mul: Double = 1.0,
    val div: Double = 1.0,
    val add: Double = 0.0,
    val sign: Boolean = false,
    val unit: String = "",
    val nullmin: Double? = null,
    val nullmax: Double? = null,
)

@Serializable
data class Signal(
    val id: String,
    val name: String = id,
    val fmt: SignalFormat,
    val role: SignalRole? = null,
)

@Serializable
data class ObdCommand(
    val hdr: String,
    val rax: String,
    val eax: String? = null,
    val fcm1: Boolean = false,
    val cmd: Map<String, String>,
    val tier: PollTier,
    val confidence: Confidence,
    val enabled: Boolean = true,
    val source: String = "",
    val note: String? = null,
    val signals: List<Signal>,
) {
    val service: String get() = cmd.keys.single()
    val pid: String get() = cmd.values.single()
    val request: String get() = service + pid
    val key: String get() = "$hdr.$request"
    val dataLength: Int get() = (signals.maxOf { it.fmt.bix + it.fmt.len } + 7) / 8
}

@Serializable
data class VehicleProfile(
    val id: String,
    val name: String,
    val license: String = "",
    val commands: List<ObdCommand>,
) {
    companion object {
        const val COROLLA_2022_20L = "corolla_2022_20l"
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): VehicleProfile = json.decodeFromString(serializer(), text)

        fun load(id: String = COROLLA_2022_20L): VehicleProfile {
            val stream = requireNotNull(VehicleProfile::class.java.getResourceAsStream("/profiles/$id.json")) {
                "Profile $id not bundled"
            }
            return parse(stream.use { it.readBytes().decodeToString() })
        }
    }
}

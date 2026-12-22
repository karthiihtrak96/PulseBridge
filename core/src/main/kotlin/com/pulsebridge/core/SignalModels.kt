package com.pulsebridge.core

/**
 * Screening classifications produced by [EcgAnalyzer].
 * These are informational wellness labels, never clinical diagnoses.
 */
enum class RhythmStatus(val displayName: String, val summary: String) {
    SINUS_RHYTHM(
        "Sinus Rhythm",
        "Heart beats appear steady and evenly spaced within the normal resting range."
    ),
    HIGH_HEART_RATE(
        "High Heart Rate",
        "Average heart rate is above 100 BPM. Retest after resting quietly for 5 minutes."
    ),
    LOW_HEART_RATE(
        "Low Heart Rate",
        "Average heart rate is below 50 BPM. Normal for some athletes; consult a doctor if symptomatic."
    ),
    POSSIBLE_AFIB(
        "Irregular Rhythm",
        "Noticeable beat-to-beat irregularity detected. Consider repeating and sharing with a physician."
    ),
    INCONCLUSIVE(
        "Inconclusive",
        "Rhythm did not clearly fit sinus or irregular patterns. Keep still and record again."
    ),
    POOR_RECORDING(
        "Poor Recording",
        "Too much noise or weak electrode contact. Tighten watch strap and rest fingertip gently."
    )
}

enum class DataOrigin(val label: String) {
    SAMSUNG_SENSOR_SDK("Galaxy Watch Sensor SDK"),
    DEMO_SIMULATION("DEMO Simulation"),
    CUFF_MANUAL("Manual Upper-Arm Cuff")
}

enum class BpCategory(val label: String) {
    LOW("Low (<90/60)"),
    NORMAL("Normal"),
    ELEVATED("Elevated"),
    STAGE_1("High · Stage 1"),
    STAGE_2("High · Stage 2"),
    CRISIS("Urgent (>180/120)")
}

data class EcgAnalysisResult(
    val rhythmStatus: RhythmStatus,
    val heartRateBpm: Int,
    val beatCount: Int,
    val rPeakIndices: List<Int>,
    val rrIntervalsMs: List<Double>,
    val sdnnMs: Double,
    val rmssdMs: Double,
    val pnn50Percent: Double,
    val signalQualityScore: Double,
    val filteredSamplesMv: FloatArray
)

data class EcgSession(
    val id: String,
    val timestampEpochMs: Long,
    val durationSec: Int,
    val sampleRateHz: Int,
    val ppgSampleRateHz: Int,
    val origin: DataOrigin,
    val wrist: String,
    val samplesMv: List<Float>,
    val ppgSamples: List<Float>,
    val rPeakIndices: List<Int>,
    val heartRateBpm: Int,
    val sdnnMs: Double,
    val rmssdMs: Double,
    val pnn50Percent: Double,
    val signalQualityScore: Double,
    val rhythmStatus: RhythmStatus,
    val patMedianMs: Double?,
    val estimatedSystolic: Int?,
    val estimatedDiastolic: Int?,
    val symptoms: List<String> = emptyList(),
    val note: String = ""
)

data class BpCalibrationPoint(
    val timestampEpochMs: Long,
    val cuffSystolicMmHg: Int,
    val cuffDiastolicMmHg: Int,
    val patMs: Double
)

data class BpCalibrationModel(
    val calibratedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val interceptSys: Double,
    val slopeSys: Double,
    val interceptDia: Double,
    val slopeDia: Double,
    val referencePatMs: Double,
    val referenceSys: Double,
    val referenceDia: Double,
    val calibrationPoints: List<BpCalibrationPoint>,
    val mode: String // "linear_inv_pat" or "single_offset_fallback"
) {
    fun isExpired(nowEpochMs: Long = System.currentTimeMillis()): Boolean =
        nowEpochMs >= expiresAtEpochMs

    fun daysRemaining(nowEpochMs: Long = System.currentTimeMillis()): Int {
        val diff = expiresAtEpochMs - nowEpochMs
        if (diff <= 0L) return 0
        return ((diff + 86_399_999L) / 86_400_000L).toInt()
    }
}

data class BpReading(
    val id: String,
    val timestampEpochMs: Long,
    val systolicMmHg: Int,
    val diastolicMmHg: Int,
    val pulseBpm: Int,
    val origin: DataOrigin,
    val patMs: Double? = null,
    val arm: String = "Left",
    val posture: String = "Seated",
    val note: String = "",
    val linkedEcgSessionId: String? = null
) {
    val category: BpCategory
        get() = classifyBp(systolicMmHg, diastolicMmHg)
}

fun classifyBp(systolic: Int, diastolic: Int): BpCategory = when {
    systolic > 180 || diastolic > 120 -> BpCategory.CRISIS
    systolic >= 140 || diastolic >= 90 -> BpCategory.STAGE_2
    systolic >= 130 || diastolic >= 80 -> BpCategory.STAGE_1
    systolic >= 120 && diastolic < 80 -> BpCategory.ELEVATED
    systolic < 90 || diastolic < 60 -> BpCategory.LOW
    else -> BpCategory.NORMAL
}

object SyncPaths {
    const val ECG_SESSION = "/pulsebridge/ecg_session"
    const val BP_READING = "/pulsebridge/bp_reading"
    const val PING = "/pulsebridge/ping"
    const val PONG = "/pulsebridge/pong"
    const val CALIBRATION_SYNC = "/pulsebridge/calibration"
}

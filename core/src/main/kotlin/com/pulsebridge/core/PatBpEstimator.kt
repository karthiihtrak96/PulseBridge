package com.pulsebridge.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pulse Arrival Time (PAT) cuff-calibrated blood pressure estimator.
 *
 * How it works:
 * - Samsung Health Sensor SDK exposes simultaneous 500 Hz ECG and 100 Hz green PPG during
 *   an on-demand ECG session (or separate PPG_ON_DEMAND stream).
 * - For each ECG R-peak, we locate the corresponding systolic PPG upstroke (maximum positive
 *   first derivative, corresponding closely to the pulse wave foot arriving at the wrist)
 *   within a physiologically valid [120 ms, 450 ms] window.
 * - After 3 upper-arm cuff calibration pairs (within 80–170 / 50–110 mmHg), we fit a
 *   personalized inverse-PAT linear model:
 *       SBP = a_s + b_s * (1000 / PAT_ms)
 *       DBP = a_d + b_d * (1000 / PAT_ms)
 *   If PAT variance across the 3 resting readings is tiny, we fall back to a clean
 *   literature-informed slope anchored to the user's mean cuff reading.
 *
 * Important: Cuffless optical BP is an EXPERIMENTAL WELLNESS ESTIMATE only.
 * Always verify with a validated upper-arm oscillometric cuff monitor.
 */
object PatBpEstimator {

    const val CALIBRATION_VALID_DAYS = 28L
    const val MIN_CALIBRATION_POINTS = 3
    private const val MS_PER_DAY = 86_400_000L

    // Literature fallback slopes (mmHg per inverse-second of PAT) when resting PAT spread is small
    private const val FALLBACK_SYS_SLOPE = 11.5
    private const val FALLBACK_DIA_SLOPE = 7.0

    fun extractMedianPatMs(
        rPeakIndices: List<Int>,
        ecgSampleRateHz: Int,
        ppgSamples: FloatArray,
        ppgSampleRateHz: Int
    ): Double? {
        if (rPeakIndices.size < 3 || ppgSamples.size < ppgSampleRateHz * 3) return null

        // Invert/normalize PPG if watch sensor reports raw light absorption (negative peaks)
        val cleanedPpg = detrendPpg(ppgSamples, ppgSampleRateHz)
        val pats = ArrayList<Double>()

        for (rIdx in rPeakIndices) {
            val rTimeSec = rIdx.toDouble() / ecgSampleRateHz
            val winStartIdx = ((rTimeSec + 0.12) * ppgSampleRateHz).toInt()
            val winEndIdx = ((rTimeSec + 0.45) * ppgSampleRateHz).toInt()
            if (winStartIdx < 1 || winEndIdx >= cleanedPpg.size - 1) continue

            // Locate steepest systolic upstroke (max dPPG/dt) inside the pulse arrival window
            var bestSlopeIdx = winStartIdx
            var bestSlope = Float.NEGATIVE_INFINITY
            for (j in winStartIdx until winEndIdx) {
                val slope = cleanedPpg[j + 1] - cleanedPpg[j - 1]
                if (slope > bestSlope) {
                    bestSlope = slope
                    bestSlopeIdx = j
                }
            }
            if (bestSlope <= 0f) continue

            val ppgUpstrokeTimeMs = (bestSlopeIdx * 1000.0) / ppgSampleRateHz
            val patMs = ppgUpstrokeTimeMs - (rTimeSec * 1000.0)
            if (patMs in 130.0..440.0) {
                pats.add(patMs)
            }
        }

        if (pats.size < 3) return null
        pats.sort()
        val mid = pats.size / 2
        return if (pats.size % 2 == 1) pats[mid] else (pats[mid - 1] + pats[mid]) / 2.0
    }

    fun isCalibrationValueValid(systolic: Int, diastolic: Int): Boolean {
        return systolic in 80..170 && diastolic in 50..110 && systolic - diastolic >= 20
    }

    fun calibrate(
        points: List<BpCalibrationPoint>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): BpCalibrationModel? {
        val valid = points.filter {
            isCalibrationValueValid(it.cuffSystolicMmHg, it.cuffDiastolicMmHg) &&
                it.patMs in 130.0..440.0
        }
        if (valid.size < MIN_CALIBRATION_POINTS) return null

        val xs = valid.map { 1000.0 / it.patMs }
        val ysSys = valid.map { it.cuffSystolicMmHg.toDouble() }
        val ysDia = valid.map { it.cuffDiastolicMmHg.toDouble() }

        val meanX = xs.average()
        val meanSys = ysSys.average()
        val meanDia = ysDia.average()
        val meanPat = valid.map { it.patMs }.average()

        var sxx = 0.0
        var sxySys = 0.0
        var sxyDia = 0.0
        for (i in xs.indices) {
            val dx = xs[i] - meanX
            sxx += dx * dx
            sxySys += dx * (ysSys[i] - meanSys)
            sxyDia += dx * (ysDia[i] - meanDia)
        }

        // Only trust fitted regression slope if resting calibration PAT has meaningful spread
        val useRegression = sxx > 0.02
        val rawSlopeSys = if (useRegression) sxySys / sxx else FALLBACK_SYS_SLOPE
        val rawSlopeDia = if (useRegression) sxyDia / sxx else FALLBACK_DIA_SLOPE

        // Physiologically, shorter PAT (higher 1000/PAT) increases BP -> clamp to positive sane bounds
        val slopeSys = rawSlopeSys.coerceIn(4.0, 28.0)
        val slopeDia = rawSlopeDia.coerceIn(2.0, 18.0)
        val interceptSys = meanSys - slopeSys * meanX
        val interceptDia = meanDia - slopeDia * meanX

        return BpCalibrationModel(
            calibratedAtEpochMs = nowEpochMs,
            expiresAtEpochMs = nowEpochMs + CALIBRATION_VALID_DAYS * MS_PER_DAY,
            interceptSys = interceptSys,
            slopeSys = slopeSys,
            interceptDia = interceptDia,
            slopeDia = slopeDia,
            referencePatMs = meanPat,
            referenceSys = meanSys,
            referenceDia = meanDia,
            calibrationPoints = valid,
            mode = if (useRegression) "linear_inv_pat" else "single_offset_fallback"
        )
    }

    fun estimate(
        patMs: Double,
        model: BpCalibrationModel,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Pair<Int, Int>? {
        if (patMs !in 120.0..450.0) return null
        if (model.isExpired(nowEpochMs)) return null

        val invPat = 1000.0 / patMs
        val estSys = (model.interceptSys + model.slopeSys * invPat).roundToInt().coerceIn(70, 180)
        var estDia = (model.interceptDia + model.slopeDia * invPat).roundToInt().coerceIn(40, 120)
        if (estDia >= estSys - 15) {
            estDia = (estSys - 20).coerceIn(40, 120)
        }
        return estSys to estDia
    }

    private fun detrendPpg(raw: FloatArray, sampleRateHz: Int): FloatArray {
        val window = max(5, sampleRateHz) // ~1 second moving baseline
        val n = raw.size
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + raw[i]
        val half = window / 2
        val out = FloatArray(n)
        for (i in 0 until n) {
            val l = max(0, i - half)
            val r = min(n, i + half + 1)
            out[i] = (raw[i] - (prefix[r] - prefix[l]) / (r - l)).toFloat()
        }
        return out
    }
}

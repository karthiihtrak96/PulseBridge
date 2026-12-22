package com.pulsebridge.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin DSP analyzer for single-lead (Lead I-like) Galaxy Watch ECG waveforms.
 *
 * Pipeline:
 * 1. Baseline wander removal via centered moving-average high-pass subtraction (~0.5 Hz cutoff).
 * 2. Mains hum notch/smoothing filter tuned for 50 Hz (India/EU) powerline interference.
 * 3. Pan-Tompkins-inspired derivative + squaring + moving-window integration for R-peak detection.
 * 4. Peak refinement to exact local maximum in the filtered ECG trace.
 * 5. HRV metrics (SDNN, RMSSD, pNN50) and wellness rhythm screening.
 *
 * Disclaimer: For personal wellness exploration only; not a diagnostic medical device.
 */
object EcgAnalyzer {

    const val DEFAULT_ECG_SAMPLE_RATE_HZ = 500
    private const val MIN_REFRACTORY_MS = 240.0
    private const val MAX_VALID_MV = 5.0f

    fun analyze(
        rawSamplesMv: FloatArray,
        sampleRateHz: Int = DEFAULT_ECG_SAMPLE_RATE_HZ,
        mainsFrequencyHz: Int = 50
    ): EcgAnalysisResult {
        if (rawSamplesMv.size < sampleRateHz * 3) {
            return EcgAnalysisResult(
                rhythmStatus = RhythmStatus.POOR_RECORDING,
                heartRateBpm = 0,
                beatCount = 0,
                rPeakIndices = emptyList(),
                rrIntervalsMs = emptyList(),
                sdnnMs = 0.0,
                rmssdMs = 0.0,
                pnn50Percent = 0.0,
                signalQualityScore = 0.0,
                filteredSamplesMv = rawSamplesMv.copyOf()
            )
        }

        // 1. Sanitize non-finite values WITHOUT clamping DC offset!
        // Real BioActive raw ECG_MV often carries a large DC skin-electrode offset (+5 to +50 mV)
        // when the finger touches the button; clamping before baseline removal destroys the QRS wave.
        val sanitized = FloatArray(rawSamplesMv.size) { i ->
            val v = rawSamplesMv[i]
            if (v.isFinite()) v else 0f
        }

        // 2. Remove DC offset & baseline wander FIRST (centered moving-average ~0.55 s window)
        val baselineWindow = max(5, (sampleRateHz * 0.55).toInt())
        val baselineFreeRaw = subtractMovingAverage(sanitized, baselineWindow)

        // 3. Clamp extreme residual AC electrode-pop spikes only AFTER DC is removed
        val baselineFree = FloatArray(baselineFreeRaw.size) { i ->
            baselineFreeRaw[i].coerceIn(-MAX_VALID_MV, MAX_VALID_MV)
        }

        // 4. 50 Hz (or 60 Hz) comb/notch moving average of exactly one mains cycle
        val notchWindow = max(1, sampleRateHz / mainsFrequencyHz)
        val notched = applyMovingAverage(baselineFree, notchWindow)

        // 5. Light smoothing (~12 ms) to suppress high-frequency muscle artifact
        val smoothWindow = max(1, (sampleRateHz * 0.012).toInt())
        val filtered = applyMovingAverage(notched, smoothWindow)

        // 6. Signal quality check on DC-removed signal (amplitude range + AC saturation ratio)
        val quality = estimateSignalQuality(baselineFreeRaw, filtered)

        // 7. R-peak detection via Pan-Tompkins-style squared derivative + MWI
        val rPeaks = detectRPeaks(filtered, sampleRateHz)

        if (rPeaks.size < 4 || quality < 0.25) {
            return EcgAnalysisResult(
                rhythmStatus = RhythmStatus.POOR_RECORDING,
                heartRateBpm = 0,
                beatCount = rPeaks.size,
                rPeakIndices = rPeaks,
                rrIntervalsMs = emptyList(),
                sdnnMs = 0.0,
                rmssdMs = 0.0,
                pnn50Percent = 0.0,
                signalQualityScore = quality,
                filteredSamplesMv = filtered
            )
        }

        // 7. Compute R-R intervals and reject extreme single-beat outliers (>220 BPM or <28 BPM)
        val rrMs = ArrayList<Double>(rPeaks.size - 1)
        for (i in 1 until rPeaks.size) {
            val deltaMs = (rPeaks[i] - rPeaks[i - 1]) * 1000.0 / sampleRateHz
            if (deltaMs in 270.0..2150.0) {
                rrMs.add(deltaMs)
            }
        }

        if (rrMs.size < 3) {
            return EcgAnalysisResult(
                rhythmStatus = RhythmStatus.POOR_RECORDING,
                heartRateBpm = 0,
                beatCount = rPeaks.size,
                rPeakIndices = rPeaks,
                rrIntervalsMs = rrMs,
                sdnnMs = 0.0,
                rmssdMs = 0.0,
                pnn50Percent = 0.0,
                signalQualityScore = quality,
                filteredSamplesMv = filtered
            )
        }

        val meanRr = rrMs.average()
        val bpm = (60_000.0 / meanRr).toInt().coerceIn(28, 220)
        val sdnn = computeStdDev(rrMs, meanRr)
        val rmssd = computeRmssd(rrMs)
        val pnn50 = computePnn50(rrMs)

        // 8. Heuristic rhythm classification
        val cv = if (meanRr > 0) sdnn / meanRr else 0.0
        val rmssdRatio = if (meanRr > 0) rmssd / meanRr else 0.0
        val status = when {
            quality < 0.35 -> RhythmStatus.POOR_RECORDING
            (rmssdRatio > 0.145 && pnn50 > 28.0) || (cv > 0.16 && rmssd > 105.0) ->
                RhythmStatus.POSSIBLE_AFIB
            bpm > 100 -> RhythmStatus.HIGH_HEART_RATE
            bpm < 50 -> RhythmStatus.LOW_HEART_RATE
            cv <= 0.13 && rmssdRatio <= 0.14 -> RhythmStatus.SINUS_RHYTHM
            else -> RhythmStatus.INCONCLUSIVE
        }

        return EcgAnalysisResult(
            rhythmStatus = status,
            heartRateBpm = bpm,
            beatCount = rPeaks.size,
            rPeakIndices = rPeaks,
            rrIntervalsMs = rrMs,
            sdnnMs = sdnn,
            rmssdMs = rmssd,
            pnn50Percent = pnn50,
            signalQualityScore = quality,
            filteredSamplesMv = filtered
        )
    }

    fun downsample(samples: List<Float>, targetCount: Int): List<Float> {
        if (samples.size <= targetCount || targetCount <= 0) return samples
        val step = samples.size.toDouble() / targetCount
        val out = ArrayList<Float>(targetCount)
        var i = 0
        while (i < targetCount) {
            val start = (i * step).toInt()
            val end = min(samples.size, max(start + 1, ((i + 1) * step).toInt()))
            // Preserve peaks within each bucket (min or max with larger magnitude from median)
            var best = samples[start]
            for (j in start until end) {
                if (abs(samples[j]) > abs(best)) best = samples[j]
            }
            out.add(best)
            i++
        }
        return out
    }

    private fun subtractMovingAverage(input: FloatArray, window: Int): FloatArray {
        val avg = applyMovingAverage(input, window)
        return FloatArray(input.size) { i -> input[i] - avg[i] }
    }

    private fun applyMovingAverage(input: FloatArray, window: Int): FloatArray {
        if (window <= 1) return input.copyOf()
        val n = input.size
        val out = FloatArray(n)
        val half = window / 2
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) {
            prefix[i + 1] = prefix[i] + input[i]
        }
        for (i in 0 until n) {
            val l = max(0, i - half)
            val r = min(n, i + half + 1)
            out[i] = ((prefix[r] - prefix[l]) / (r - l)).toFloat()
        }
        return out
    }

    private fun estimateSignalQuality(raw: FloatArray, filtered: FloatArray): Double {
        // Ignore first 1s settling transient if recording is long enough
        val startIdx = if (filtered.size > DEFAULT_ECG_SAMPLE_RATE_HZ * 6) DEFAULT_ECG_SAMPLE_RATE_HZ else 0
        val count = (filtered.size - startIdx).coerceAtLeast(1)

        var satCount = 0
        var sumSq = 0.0
        val mags = FloatArray(count)
        for (k in 0 until count) {
            val i = startIdx + k
            if (abs(raw[i]) >= MAX_VALID_MV * 0.96f) satCount++
            val v = filtered[i].toDouble()
            sumSq += v * v
            mags[k] = abs(filtered[i])
        }
        mags.sort()
        val p99 = mags[(count * 0.99).toInt().coerceIn(0, count - 1)]
        val p95 = mags[(count * 0.95).toInt().coerceIn(0, count - 1)]
        val rms = sqrt(sumSq / count)
        val satRatio = satCount.toDouble() / count

        // Good Lead-I ECG typically has RMS 0.04–0.65 mV and p99 0.25–2.8 mV
        val ampScore = when {
            p99 < 0.08f || rms < 0.015 -> 0.15
            p95 > 3.5f -> 0.45
            else -> 0.95
        }
        val satPenalty = (satRatio * 2.5).coerceIn(0.0, 0.7)
        val peakToRms = if (rms > 1e-6) (p99 / rms).coerceIn(0.0, 14.0) else 0.0
        val crestBonus = if (peakToRms in 2.2..12.0) 0.05 else -0.10
        return (ampScore - satPenalty + crestBonus).coerceIn(0.0, 1.0)
    }

    private fun detectRPeaks(filtered: FloatArray, sampleRateHz: Int): List<Int> {
        val n = filtered.size
        // Five-point derivative squared
        val energy = FloatArray(n)
        for (i in 2 until n - 2) {
            val d = (-filtered[i - 2] - 2f * filtered[i - 1] + 2f * filtered[i + 1] + filtered[i + 2]) / 8f
            energy[i] = d * d
        }
        // Moving window integration (~110 ms QRS width)
        val mwiWindow = max(3, (sampleRateHz * 0.11).toInt())
        val mwi = applyMovingAverage(energy, mwiWindow)

        // Exclude first 1s contact transient when computing threshold on long recordings
        val trim = if (n > sampleRateHz * 6) sampleRateHz else 0
        val sorted = mwi.copyOfRange(trim, n)
        sorted.sort()
        val p97 = sorted[(sorted.size * 0.97).toInt().coerceIn(0, sorted.size - 1)]
        val p50 = sorted[(sorted.size * 0.50).toInt().coerceIn(0, sorted.size - 1)]
        val threshold = p50 + (p97 - p50) * 0.30f
        if (threshold <= 1e-8f) return emptyList()

        // Detect dominant QRS polarity (supports both left- and right-wrist wearing)
        var maxPos = 0f
        var maxNeg = 0f
        for (i in trim until n) {
            if (filtered[i] > maxPos) maxPos = filtered[i]
            if (-filtered[i] > maxNeg) maxNeg = -filtered[i]
        }
        val usePositive = maxPos >= maxNeg * 0.75f

        val refractory = (sampleRateHz * MIN_REFRACTORY_MS / 1000.0).toInt()
        val searchRadius = max(4, (sampleRateHz * 0.08).toInt())
        val peaks = ArrayList<Int>()
        var lastPeak = -refractory

        for (i in max(1, trim) until n - 1) {
            if (mwi[i] > threshold && mwi[i] >= mwi[i - 1] && mwi[i] > mwi[i + 1]) {
                if (i - lastPeak >= refractory) {
                    val l = max(0, i - searchRadius)
                    val r = min(n - 1, i + searchRadius)
                    var bestIdx = i
                    var bestVal = if (usePositive) filtered[i] else -filtered[i]
                    for (j in l..r) {
                        val candidate = if (usePositive) filtered[j] else -filtered[j]
                        if (candidate > bestVal) {
                            bestVal = candidate
                            bestIdx = j
                        }
                    }
                    if (peaks.isEmpty() || bestIdx - peaks.last() >= refractory) {
                        peaks.add(bestIdx)
                        lastPeak = bestIdx
                    }
                }
            }
        }
        return peaks
    }

    private fun computeStdDev(values: List<Double>, mean: Double): Double {
        if (values.size < 2) return 0.0
        var sum = 0.0
        for (v in values) {
            val d = v - mean
            sum += d * d
        }
        return sqrt(sum / (values.size - 1))
    }

    private fun computeRmssd(rrMs: List<Double>): Double {
        if (rrMs.size < 2) return 0.0
        var sumSq = 0.0
        for (i in 1 until rrMs.size) {
            val diff = rrMs[i] - rrMs[i - 1]
            sumSq += diff * diff
        }
        return sqrt(sumSq / (rrMs.size - 1))
    }

    private fun computePnn50(rrMs: List<Double>): Double {
        if (rrMs.size < 2) return 0.0
        var over50 = 0
        for (i in 1 until rrMs.size) {
            if (abs(rrMs[i] - rrMs[i - 1]) > 50.0) over50++
        }
        return over50 * 100.0 / (rrMs.size - 1)
    }
}

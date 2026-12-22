package com.pulsebridge.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin DSP analyzer for single-lead (Lead I-like) Galaxy Watch ECG waveforms.
 *
 * Pipeline:
 * 1. Sanitize non-finite values WITHOUT clamping DC offset (handles large skin-electrode polarization).
 * 2. Baseline wander & DC offset removal via centered moving-average subtraction (~0.55 s window).
 * 3. Residual AC spike clamping, 50 Hz mains notch (India/EU), and 12 ms muscle smoothing.
 * 4. Per-second artifact gating (median-RMS window SQI) to automatically exclude finger-touch
 *    settling transients and hand-motion bursts without polluting R-peak thresholds or HRV.
 * 5. Pan-Tompkins-inspired R-peak detection strictly inside clean windows, with auto QRS polarity.
 * 6. Contiguous clean-segment R-R intervals, HRV (SDNN, RMSSD, pNN50), and wellness rhythm screening.
 *
 * Disclaimer: For personal wellness exploration only; not a diagnostic medical device.
 */
object EcgAnalyzer {

    const val DEFAULT_ECG_SAMPLE_RATE_HZ = 500
    private const val MIN_REFRACTORY_MS = 260.0
    private const val MAX_VALID_MV = 5.0f

    fun analyze(
        rawSamplesMv: FloatArray,
        sampleRateHz: Int = DEFAULT_ECG_SAMPLE_RATE_HZ,
        mainsFrequencyHz: Int = 50
    ): EcgAnalysisResult {
        if (rawSamplesMv.size < sampleRateHz * 3) {
            return poorResult(rawSamplesMv.copyOf(), 0.0, emptyList())
        }

        // 1. Sanitize non-finite values WITHOUT clamping DC offset!
        val sanitized = FloatArray(rawSamplesMv.size) { i ->
            val v = rawSamplesMv[i]
            if (v.isFinite()) v else 0f
        }

        // 2. Remove DC offset & baseline wander FIRST (~0.55 s centered moving average)
        val baselineWindow = max(5, (sampleRateHz * 0.55).toInt())
        val baselineFreeRaw = subtractMovingAverage(sanitized, baselineWindow)

        // 3. Clamp extreme residual AC spikes only AFTER DC is removed
        val baselineFree = FloatArray(baselineFreeRaw.size) { i ->
            baselineFreeRaw[i].coerceIn(-MAX_VALID_MV, MAX_VALID_MV)
        }

        // 4. 50 Hz (or 60 Hz) comb/notch moving average of exactly one mains cycle
        val notchWindow = max(1, sampleRateHz / mainsFrequencyHz)
        val notched = applyMovingAverage(baselineFree, notchWindow)

        // 5. Light smoothing (~12 ms) to suppress high-frequency muscle artifact
        val smoothWindow = max(1, (sampleRateHz * 0.012).toInt())
        val filtered = applyMovingAverage(notched, smoothWindow)

        // 6. Per-second artifact gating (SQI windowing)
        val cleanWindowMask = buildCleanWindowMask(filtered, sampleRateHz)
        val cleanFraction = if (cleanWindowMask.isNotEmpty()) {
            cleanWindowMask.count { it }.toDouble() / cleanWindowMask.size
        } else 0.0

        // 7. Signal quality check computed on clean windows
        val quality = estimateSignalQuality(filtered, cleanWindowMask, sampleRateHz, cleanFraction)

        // 8. R-peak detection strictly inside clean windows
        val rPeaks = detectRPeaks(filtered, sampleRateHz, cleanWindowMask)

        if (rPeaks.size < 4 || quality < 0.25 || cleanFraction < 0.25) {
            return poorResult(filtered, quality, rPeaks)
        }

        // 9. Build contiguous clean R-R interval groups (never bridge across a noisy gap!)
        val rrGroups = ArrayList<MutableList<Double>>()
        var currentGroup = ArrayList<Double>()
        for (i in 1 until rPeaks.size) {
            val w0 = (rPeaks[i - 1] / sampleRateHz).coerceIn(0, cleanWindowMask.size - 1)
            val w1 = (rPeaks[i] / sampleRateHz).coerceIn(0, cleanWindowMask.size - 1)
            val allClean = (w0..w1).all { cleanWindowMask[it] }
            val deltaMs = (rPeaks[i] - rPeaks[i - 1]) * 1000.0 / sampleRateHz
            if (allClean && deltaMs in 270.0..2150.0) {
                currentGroup.add(deltaMs)
            } else if (currentGroup.isNotEmpty()) {
                rrGroups.add(currentGroup)
                currentGroup = ArrayList()
            }
        }
        if (currentGroup.isNotEmpty()) rrGroups.add(currentGroup)

        val rrMs = rrGroups.flatten()
        if (rrMs.size < 3) {
            return poorResult(filtered, quality, rPeaks)
        }

        // Compute successive differences ONLY within contiguous clean groups
        val succDiffs = ArrayList<Double>()
        for (group in rrGroups) {
            for (i in 1 until group.size) {
                succDiffs.add(group[i] - group[i - 1])
            }
        }

        val meanRr = rrMs.average()
        val bpm = (60_000.0 / meanRr).toInt().coerceIn(28, 220)
        val sdnn = computeStdDev(rrMs, meanRr)
        val rmssd = if (succDiffs.isNotEmpty()) {
            sqrt(succDiffs.sumOf { it * it } / succDiffs.size)
        } else 0.0
        val pnn50 = if (succDiffs.isNotEmpty()) {
            succDiffs.count { abs(it) > 50.0 } * 100.0 / succDiffs.size
        } else 0.0

        // 10. Heuristic rhythm classification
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
            var best = samples[start]
            for (j in start until end) {
                if (abs(samples[j]) > abs(best)) best = samples[j]
            }
            out.add(best)
            i++
        }
        return out
    }

    private fun poorResult(
        filtered: FloatArray,
        quality: Double,
        rPeaks: List<Int>
    ): EcgAnalysisResult = EcgAnalysisResult(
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

    /**
     * Marks each 1-second window as clean or noisy using median-RMS across the recording.
     * Successfully isolates finger-touch transients and end-of-recording motion bursts
     * observed on real Galaxy Watch 8 captures.
     */
    private fun buildCleanWindowMask(filtered: FloatArray, sampleRateHz: Int): BooleanArray {
        val numWins = max(1, filtered.size / sampleRateHz)
        val winRms = DoubleArray(numWins)
        val winMax = FloatArray(numWins)
        for (w in 0 until numWins) {
            val s = w * sampleRateHz
            val e = min(filtered.size, s + sampleRateHz)
            var sumSq = 0.0
            var mx = 0f
            for (i in s until e) {
                val v = filtered[i]
                sumSq += v * v
                if (abs(v) > mx) mx = abs(v)
            }
            winRms[w] = sqrt(sumSq / (e - s).coerceAtLeast(1))
            winMax[w] = mx
        }
        val sortedRms = winRms.copyOf().apply { sort() }
        val medRms = sortedRms[sortedRms.size / 2]
        if (medRms < 0.015) return BooleanArray(numWins) { false }

        val rmsCeil = medRms * 2.4
        val maxCeil = max(1.8, medRms * 8.5)
        return BooleanArray(numWins) { w ->
            winRms[w] >= 0.015 && winRms[w] <= rmsCeil && winMax[w] <= maxCeil
        }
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

    private fun estimateSignalQuality(
        filtered: FloatArray,
        cleanMask: BooleanArray,
        sampleRateHz: Int,
        cleanFraction: Double
    ): Double {
        if (cleanFraction <= 0.0) return 0.05
        var sumSq = 0.0
        var count = 0
        val mags = ArrayList<Float>(filtered.size)
        for (w in cleanMask.indices) {
            if (!cleanMask[w]) continue
            val s = w * sampleRateHz
            val e = min(filtered.size, s + sampleRateHz)
            for (i in s until e) {
                val v = filtered[i]
                sumSq += v * v
                mags.add(abs(v))
                count++
            }
        }
        if (count == 0) return 0.05
        mags.sort()
        val p98 = mags[(count * 0.98).toInt().coerceIn(0, count - 1)]
        val rms = sqrt(sumSq / count)
        val ampScore = when {
            p98 < 0.08f || rms < 0.015 -> 0.15
            p98 > 3.5f -> 0.50
            else -> 0.92
        }
        val coveragePenalty = ((1.0 - cleanFraction) * 0.35).coerceIn(0.0, 0.35)
        val crest = if (rms > 1e-6) p98 / rms else 0.0
        val crestBonus = if (crest in 2.2..11.0) 0.08 else -0.10
        return (ampScore - coveragePenalty + crestBonus).coerceIn(0.0, 1.0)
    }

    private fun detectRPeaks(
        filtered: FloatArray,
        sampleRateHz: Int,
        cleanMask: BooleanArray
    ): List<Int> {
        val n = filtered.size
        // Five-point derivative squared
        val energy = FloatArray(n)
        for (i in 2 until n - 2) {
            val d = (-filtered[i - 2] - 2f * filtered[i - 1] + 2f * filtered[i + 1] + filtered[i + 2]) / 8f
            energy[i] = d * d
        }
        val mwiWindow = max(3, (sampleRateHz * 0.11).toInt())
        val mwi = applyMovingAverage(energy, mwiWindow)

        // Compute threshold and dominant QRS polarity strictly from CLEAN windows
        val cleanMwi = ArrayList<Float>(n)
        var maxPos = 0f
        var maxNeg = 0f
        for (w in cleanMask.indices) {
            if (!cleanMask[w]) continue
            val s = w * sampleRateHz
            val e = min(n, s + sampleRateHz)
            for (i in s until e) {
                cleanMwi.add(mwi[i])
                if (filtered[i] > maxPos) maxPos = filtered[i]
                if (-filtered[i] > maxNeg) maxNeg = -filtered[i]
            }
        }
        if (cleanMwi.size < sampleRateHz * 2) return emptyList()

        cleanMwi.sort()
        val p97 = cleanMwi[(cleanMwi.size * 0.97).toInt().coerceIn(0, cleanMwi.size - 1)]
        val p50 = cleanMwi[(cleanMwi.size * 0.50).toInt().coerceIn(0, cleanMwi.size - 1)]
        val threshold = p50 + (p97 - p50) * 0.30f
        if (threshold <= 1e-8f) return emptyList()

        val usePositive = maxPos >= maxNeg * 0.75f
        val refractory = (sampleRateHz * MIN_REFRACTORY_MS / 1000.0).toInt()
        val searchRadius = max(4, (sampleRateHz * 0.08).toInt())
        val peaks = ArrayList<Int>()
        var lastPeak = -refractory

        for (i in 1 until n - 1) {
            val w = i / sampleRateHz
            if (w >= cleanMask.size || !cleanMask[w]) continue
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
                    val bw = bestIdx / sampleRateHz
                    if (bw < cleanMask.size && cleanMask[bw] &&
                        (peaks.isEmpty() || bestIdx - peaks.last() >= refractory)
                    ) {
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
}

package com.pulsebridge.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Generates realistic synthetic single-lead ECG (500 Hz) and synchronized green PPG (100 Hz)
 * waveforms for demo preview mode and automated unit tests.
 * Never used silently in place of live watch sensor readings.
 */
object WaveformGenerator {

    data class SyntheticCapture(
        val ecgSamplesMv: FloatArray,
        val ppgSamples: FloatArray,
        val ecgSampleRateHz: Int,
        val ppgSampleRateHz: Int,
        val injectedPatMs: Double
    )

    fun generate(
        durationSec: Int = 30,
        targetBpm: Int = 72,
        irregularAfib: Boolean = false,
        injectedPatMs: Double = 240.0,
        noiseMv: Float = 0.025f,
        mains50HzMv: Float = 0.02f,
        seed: Long = 42L
    ): SyntheticCapture {
        val ecgFs = 500
        val ppgFs = 100
        val rng = Random(seed)

        val ecgCount = durationSec * ecgFs
        val ppgCount = durationSec * ppgFs
        val ecg = FloatArray(ecgCount)
        val ppg = FloatArray(ppgCount)

        // Generate beat times in seconds
        val beatTimesSec = ArrayList<Double>()
        var t = 0.4
        val baseRrSec = 60.0 / targetBpm
        while (t < durationSec - 0.3) {
            beatTimesSec.add(t)
            val jitter = if (irregularAfib) {
                rng.nextDouble(-0.24, 0.28)
            } else {
                // Gentle respiratory sinus arrhythmia
                0.025 * sin(2.0 * PI * 0.22 * t)
            }
            t += (baseRrSec + jitter).coerceIn(0.36, 1.55)
        }

        // Render ECG P-QRS-T morphology
        for (i in 0 until ecgCount) {
            val sec = i.toDouble() / ecgFs
            var v = 0.0
            for (bt in beatTimesSec) {
                val dt = sec - bt
                if (dt in -0.25..0.45) {
                    if (!irregularAfib) {
                        v += gaussian(dt, -0.16, 0.022, 0.14) // P wave
                    } else {
                        // Subtle fibrillatory baseline ripple
                        v += 0.03 * sin(2.0 * PI * 6.5 * sec)
                    }
                    v += gaussian(dt, -0.026, 0.008, -0.16) // Q
                    v += gaussian(dt, 0.0, 0.011, 1.18)     // R
                    v += gaussian(dt, 0.028, 0.009, -0.28)  // S
                    v += gaussian(dt, 0.21, 0.045, 0.31)    // T
                }
            }
            // Mild respiratory baseline wander + 50 Hz mains + white sensor noise
            v += 0.06 * sin(2.0 * PI * 0.18 * sec)
            v += mains50HzMv * sin(2.0 * PI * 50.0 * sec)
            v += (rng.nextDouble(-1.0, 1.0) * noiseMv)
            ecg[i] = v.toFloat()
        }

        // Render synchronized PPG pulse waves arriving injectedPatMs after each R-peak
        val patSec = injectedPatMs / 1000.0
        for (i in 0 until ppgCount) {
            val sec = i.toDouble() / ppgFs
            var p = 0.0
            for (bt in beatTimesSec) {
                val dt = sec - (bt + patSec)
                if (dt in -0.08..0.65) {
                    // Main systolic peak (rising edge crosses max slope right around dt == 0)
                    p += gaussian(dt, 0.055, 0.042, 1.0)
                    // Dicrotic notch + diastolic wave
                    p += gaussian(dt, 0.215, 0.065, 0.38)
                }
            }
            p += 0.08 * sin(2.0 * PI * 0.18 * sec)
            p += rng.nextDouble(-0.015, 0.015)
            ppg[i] = p.toFloat()
        }

        return SyntheticCapture(
            ecgSamplesMv = ecg,
            ppgSamples = ppg,
            ecgSampleRateHz = ecgFs,
            ppgSampleRateHz = ppgFs,
            injectedPatMs = injectedPatMs
        )
    }

    private fun gaussian(x: Double, center: Double, width: Double, amp: Double): Double {
        val z = (x - center) / width
        return amp * exp(-0.5 * z * z)
    }
}

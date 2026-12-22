package com.pulsebridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CoreDspTest {

    @Test
    fun sinusRhythm68BpmDetectedAccuratelyWith50HzNoise() {
        val capture = WaveformGenerator.generate(
            durationSec = 30,
            targetBpm = 68,
            irregularAfib = false,
            mains50HzMv = 0.08f,
            noiseMv = 0.03f,
            seed = 101L
        )
        val result = EcgAnalyzer.analyze(capture.ecgSamplesMv, capture.ecgSampleRateHz, mainsFrequencyHz = 50)
        assertEquals(RhythmStatus.SINUS_RHYTHM, result.rhythmStatus)
        assertTrue("Expected HR near 68, got ${result.heartRateBpm}", abs(result.heartRateBpm - 68) <= 4)
        assertTrue("Expected good signal quality, got ${result.signalQualityScore}", result.signalQualityScore > 0.7)
        assertTrue("Expected >= 25 beats in 30s, got ${result.beatCount}", result.beatCount >= 25)
    }

    @Test
    fun largeDcOffsetAndInvertedPolarityStillDetectedAccurately() {
        val capture = WaveformGenerator.generate(
            durationSec = 30,
            targetBpm = 68,
            irregularAfib = false,
            seed = 505L
        )
        // Simulate Galaxy Watch 8 raw ECG_MV jumping to +35 mV DC offset on touch with inverted polarity
        val offsetInverted = FloatArray(capture.ecgSamplesMv.size) { i ->
            35.0f - capture.ecgSamplesMv[i]
        }
        val result = EcgAnalyzer.analyze(offsetInverted, capture.ecgSampleRateHz, mainsFrequencyHz = 50)
        assertEquals(RhythmStatus.SINUS_RHYTHM, result.rhythmStatus)
        assertTrue("Expected HR near 68, got ${result.heartRateBpm}", abs(result.heartRateBpm - 68) <= 4)
        assertTrue("Expected good quality, got ${result.signalQualityScore}", result.signalQualityScore > 0.7)
    }

    @Test
    fun realWorldTouchTransientAndMotionBurstAreGatedOut() {
        val capture = WaveformGenerator.generate(durationSec = 30, targetBpm = 72, irregularAfib = false, seed = 606L)
        val corrupted = capture.ecgSamplesMv.copyOf()
        // 0-3s: massive finger-touch settling transient (±5 mV)
        for (i in 0 until 3 * 500) {
            corrupted[i] = if ((i / 12) % 2 == 0) 5.0f else -5.0f
        }
        // 21-27s: motion artifact burst (±3.5 mV)
        for (i in 21 * 500 until 27 * 500) {
            corrupted[i] += kotlin.math.sin(i * 0.09).toFloat() * 3.5f
        }
        val result = EcgAnalyzer.analyze(corrupted, capture.ecgSampleRateHz, mainsFrequencyHz = 50)
        assertEquals("Should NOT falsely flag Irregular Rhythm", RhythmStatus.SINUS_RHYTHM, result.rhythmStatus)
        assertTrue("Expected HR near 72, got ${result.heartRateBpm}", abs(result.heartRateBpm - 72) <= 3)
        assertTrue("Expected low clean RMSSD (<55 ms), got ${result.rmssdMs}", result.rmssdMs < 55.0)
    }

    @Test
    fun highHeartRate116BpmDetected() {
        val capture = WaveformGenerator.generate(durationSec = 25, targetBpm = 116, seed = 202L)
        val result = EcgAnalyzer.analyze(capture.ecgSamplesMv, capture.ecgSampleRateHz)
        assertEquals(RhythmStatus.HIGH_HEART_RATE, result.rhythmStatus)
        assertTrue("Expected HR near 116, got ${result.heartRateBpm}", abs(result.heartRateBpm - 116) <= 5)
    }

    @Test
    fun irregularAfibPatternFlagged() {
        val capture = WaveformGenerator.generate(
            durationSec = 30,
            targetBpm = 88,
            irregularAfib = true,
            seed = 303L
        )
        val result = EcgAnalyzer.analyze(capture.ecgSamplesMv, capture.ecgSampleRateHz)
        assertEquals(RhythmStatus.POSSIBLE_AFIB, result.rhythmStatus)
        assertTrue("Expected high RMSSD, got ${result.rmssdMs}", result.rmssdMs > 80.0)
    }

    @Test
    fun flatlineReturnsPoorRecording() {
        val flat = FloatArray(500 * 10) { 0f }
        val result = EcgAnalyzer.analyze(flat, 500)
        assertEquals(RhythmStatus.POOR_RECORDING, result.rhythmStatus)
    }

    @Test
    fun patExtractionMatchesInjectedDelay() {
        val targetPatMs = 248.0
        val capture = WaveformGenerator.generate(
            durationSec = 30,
            targetBpm = 72,
            injectedPatMs = targetPatMs,
            seed = 404L
        )
        val ecg = EcgAnalyzer.analyze(capture.ecgSamplesMv, capture.ecgSampleRateHz)
        val pat = PatBpEstimator.extractMedianPatMs(
            ecg.rPeakIndices,
            capture.ecgSampleRateHz,
            capture.ppgSamples,
            capture.ppgSampleRateHz
        )
        assertNotNull("Expected valid PAT", pat)
        assertTrue("Expected PAT near $targetPatMs ms, got $pat", abs(pat!! - targetPatMs) <= 22.0)
    }

    @Test
    fun threePointCuffCalibrationAnd28DayExpiry() {
        val now = 1_700_000_000_000L
        val pts = listOf(
            BpCalibrationPoint(now, 118, 76, 250.0),
            BpCalibrationPoint(now + 1000, 122, 80, 244.0),
            BpCalibrationPoint(now + 2000, 126, 82, 236.0)
        )
        val model = PatBpEstimator.calibrate(pts, nowEpochMs = now)
        assertNotNull(model)
        assertFalse(model!!.isExpired(now + 10 * 86_400_000L))
        assertEquals(18, model.daysRemaining(now + 10 * 86_400_000L))
        assertTrue(model.isExpired(now + 29 * 86_400_000L))

        val estMid = PatBpEstimator.estimate(244.0, model, now + 1000)
        assertNotNull(estMid)
        assertTrue("Expected SBP near 122, got ${estMid!!.first}", abs(estMid.first - 122) <= 6)
        assertTrue("Expected DBP near 80, got ${estMid.second}", abs(estMid.second - 80) <= 6)

        // Expired model must refuse estimation
        assertNull(PatBpEstimator.estimate(244.0, model, now + 30 * 86_400_000L))
    }

    @Test
    fun jsonRoundTripForSessionBpAndCalibration() {
        val now = 1_700_000_000_000L
        val session = EcgSession(
            id = "ecg-001",
            timestampEpochMs = now,
            durationSec = 30,
            sampleRateHz = 500,
            ppgSampleRateHz = 100,
            origin = DataOrigin.DEMO_SIMULATION,
            wrist = "Left",
            samplesMv = listOf(0.1f, 0.9f, -0.2f),
            ppgSamples = listOf(0.2f, 0.8f),
            rPeakIndices = listOf(1),
            heartRateBpm = 72,
            sdnnMs = 42.3,
            rmssdMs = 36.1,
            pnn50Percent = 12.5,
            signalQualityScore = 0.94,
            rhythmStatus = RhythmStatus.SINUS_RHYTHM,
            patMedianMs = 242.5,
            estimatedSystolic = 121,
            estimatedDiastolic = 79,
            symptoms = listOf("None"),
            note = "Morning resting \"check\""
        )
        val decoded = SignalJsonCodec.decodeEcgSession(SignalJsonCodec.encodeEcgSession(session))
        assertEquals(session.id, decoded.id)
        assertEquals(session.heartRateBpm, decoded.heartRateBpm)
        assertEquals(session.rhythmStatus, decoded.rhythmStatus)
        assertEquals(session.note, decoded.note)
        assertEquals(session.estimatedSystolic, decoded.estimatedSystolic)

        val bp = BpReading("bp-1", now, 120, 78, 70, DataOrigin.CUFF_MANUAL, null, "Left", "Seated", "Omron HEM")
        val bpDecoded = SignalJsonCodec.decodeBpReading(SignalJsonCodec.encodeBpReading(bp))
        assertEquals(bp.systolicMmHg, bpDecoded.systolicMmHg)
        assertEquals(bp.note, bpDecoded.note)
        assertEquals(BpCategory.ELEVATED, bpDecoded.category)
    }
}

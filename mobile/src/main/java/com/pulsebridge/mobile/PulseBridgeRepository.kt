package com.pulsebridge.mobile

import android.content.Context
import com.pulsebridge.core.BpCalibrationModel
import com.pulsebridge.core.BpCalibrationPoint
import com.pulsebridge.core.BpReading
import com.pulsebridge.core.DataOrigin
import com.pulsebridge.core.EcgAnalyzer
import com.pulsebridge.core.EcgSession
import com.pulsebridge.core.PatBpEstimator
import com.pulsebridge.core.SignalJsonCodec
import com.pulsebridge.core.SyncPaths
import com.pulsebridge.core.WaveformGenerator
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.UUID

/**
 * Thread-safe local repository persisting ECG sessions, blood pressure readings,
 * and cuff calibration state inside the OnePlus 13S app's private storage.
 */
object PulseBridgeRepository {
    private const val ECG_FILE = "ecg_sessions.json"
    private const val BP_FILE = "bp_readings.json"
    private const val CAL_FILE = "bp_calibration.json"

    private val lock = Any()
    private var initialized = false

    private val _ecgSessions = MutableStateFlow<List<EcgSession>>(emptyList())
    val ecgSessions: StateFlow<List<EcgSession>> = _ecgSessions.asStateFlow()

    private val _bpReadings = MutableStateFlow<List<BpReading>>(emptyList())
    val bpReadings: StateFlow<List<BpReading>> = _bpReadings.asStateFlow()

    private val _calibration = MutableStateFlow<BpCalibrationModel?>(null)
    val calibration: StateFlow<BpCalibrationModel?> = _calibration.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (initialized) return
            val dir = context.applicationContext.filesDir
            _ecgSessions.value = readText(File(dir, ECG_FILE))
                ?.let { runCatching { SignalJsonCodec.decodeEcgSessionList(it) }.getOrNull() }
                .orEmpty()
                .sortedByDescending { it.timestampEpochMs }

            _bpReadings.value = readText(File(dir, BP_FILE))
                ?.let { runCatching { SignalJsonCodec.decodeBpList(it) }.getOrNull() }
                .orEmpty()
                .sortedByDescending { it.timestampEpochMs }

            _calibration.value = readText(File(dir, CAL_FILE))
                ?.let { runCatching { SignalJsonCodec.decodeCalibrationModel(it) }.getOrNull() }

            initialized = true
        }
    }

    fun addEcgSession(context: Context, session: EcgSession) {
        init(context)
        synchronized(lock) {
            val next = (_ecgSessions.value.filterNot { it.id == session.id } + session)
                .sortedByDescending { it.timestampEpochMs }
            _ecgSessions.value = next
            writeAtomic(File(context.filesDir, ECG_FILE), SignalJsonCodec.encodeEcgList(next))

            // Automatically record estimated BP entry when a valid calibrated PAT estimate is present
            if (session.estimatedSystolic != null && session.estimatedDiastolic != null) {
                val bp = BpReading(
                    id = "bp-from-${session.id}",
                    timestampEpochMs = session.timestampEpochMs,
                    systolicMmHg = session.estimatedSystolic!!,
                    diastolicMmHg = session.estimatedDiastolic!!,
                    pulseBpm = session.heartRateBpm,
                    origin = session.origin,
                    patMs = session.patMedianMs,
                    arm = session.wrist,
                    posture = "Seated",
                    note = "From watch ECG/PAT session",
                    linkedEcgSessionId = session.id
                )
                val nextBp = (_bpReadings.value.filterNot { it.id == bp.id } + bp)
                    .sortedByDescending { it.timestampEpochMs }
                _bpReadings.value = nextBp
                writeAtomic(File(context.filesDir, BP_FILE), SignalJsonCodec.encodeBpList(nextBp))
            }
        }
    }

    fun updateEcgNote(context: Context, sessionId: String, note: String, symptoms: List<String>) {
        init(context)
        synchronized(lock) {
            val next = _ecgSessions.value.map {
                if (it.id == sessionId) it.copy(note = note, symptoms = symptoms) else it
            }
            _ecgSessions.value = next
            writeAtomic(File(context.filesDir, ECG_FILE), SignalJsonCodec.encodeEcgList(next))
        }
    }

    fun deleteEcgSession(context: Context, sessionId: String) {
        init(context)
        synchronized(lock) {
            val next = _ecgSessions.value.filterNot { it.id == sessionId }
            _ecgSessions.value = next
            writeAtomic(File(context.filesDir, ECG_FILE), SignalJsonCodec.encodeEcgList(next))
        }
    }

    fun addBpReading(context: Context, reading: BpReading) {
        init(context)
        synchronized(lock) {
            val next = (_bpReadings.value.filterNot { it.id == reading.id } + reading)
                .sortedByDescending { it.timestampEpochMs }
            _bpReadings.value = next
            writeAtomic(File(context.filesDir, BP_FILE), SignalJsonCodec.encodeBpList(next))
        }
    }

    fun deleteBpReading(context: Context, readingId: String) {
        init(context)
        synchronized(lock) {
            val next = _bpReadings.value.filterNot { it.id == readingId }
            _bpReadings.value = next
            writeAtomic(File(context.filesDir, BP_FILE), SignalJsonCodec.encodeBpList(next))
        }
    }

    fun saveCalibration(context: Context, model: BpCalibrationModel) {
        init(context)
        synchronized(lock) {
            _calibration.value = model
            writeAtomic(File(context.filesDir, CAL_FILE), SignalJsonCodec.encodeCalibrationModel(model))
        }
    }

    suspend fun pushCalibrationToWatch(context: Context, model: BpCalibrationModel): Result<Int> =
        runCatching {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            val bytes = SignalJsonCodec.encodeCalibrationModel(model).toByteArray(Charsets.UTF_8)
            var count = 0
            for (node in nodes) {
                Wearable.getMessageClient(context)
                    .sendMessage(node.id, SyncPaths.CALIBRATION_SYNC, bytes)
                    .await()
                count++
            }
            count
        }

    suspend fun pingWatch(context: Context): Result<String> = runCatching {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        val watch = nodes.firstOrNull() ?: return@runCatching "No watch connected"
        Wearable.getMessageClient(context)
            .sendMessage(watch.id, SyncPaths.PING, "ping".toByteArray())
            .await()
        "Pinged ${watch.displayName}"
    }

    suspend fun connectedWatchName(context: Context): String? = runCatching {
        Wearable.getNodeClient(context).connectedNodes.await().firstOrNull()?.displayName
    }.getOrNull()

    fun addDemoSession(context: Context, irregular: Boolean = false) {
        val now = System.currentTimeMillis()
        val synth = WaveformGenerator.generate(
            durationSec = 30,
            targetBpm = if (irregular) 92 else (68 + (now % 14).toInt()),
            irregularAfib = irregular,
            injectedPatMs = if (irregular) 226.0 else 242.0,
            seed = now
        )
        val analysis = EcgAnalyzer.analyze(synth.ecgSamplesMv, 500, mainsFrequencyHz = 50)
        val pat = PatBpEstimator.extractMedianPatMs(
            analysis.rPeakIndices, 500, synth.ppgSamples, 100
        )
        val cal = _calibration.value
        val est = if (pat != null && cal != null && !cal.isExpired(now)) {
            PatBpEstimator.estimate(pat, cal, now)
        } else null

        val compactCount = 2000
        val scale = compactCount.toDouble() / analysis.filteredSamplesMv.size
        val session = EcgSession(
            id = "demo-${UUID.randomUUID().toString().take(6)}",
            timestampEpochMs = now,
            durationSec = 30,
            sampleRateHz = 500,
            ppgSampleRateHz = 100,
            origin = DataOrigin.DEMO_SIMULATION,
            wrist = "Left",
            samplesMv = EcgAnalyzer.downsample(analysis.filteredSamplesMv.toList(), compactCount),
            ppgSamples = EcgAnalyzer.downsample(synth.ppgSamples.toList(), 600),
            rPeakIndices = analysis.rPeakIndices.map { (it * scale).toInt() },
            heartRateBpm = analysis.heartRateBpm,
            sdnnMs = analysis.sdnnMs,
            rmssdMs = analysis.rmssdMs,
            pnn50Percent = analysis.pnn50Percent,
            signalQualityScore = analysis.signalQualityScore,
            rhythmStatus = analysis.rhythmStatus,
            patMedianMs = pat,
            estimatedSystolic = est?.first,
            estimatedDiastolic = est?.second,
            symptoms = if (irregular) listOf("Palpitations") else listOf("None"),
            note = if (irregular) "Simulated irregular rhythm sample" else "Simulated resting sinus sample"
        )
        addEcgSession(context, session)
    }

    fun addDemoCuffReadings(context: Context) {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val samples = listOf(
            BpReading("demo-bp-1", now - 4 * day, 124, 81, 74, DataOrigin.CUFF_MANUAL, 238.0, "Left", "Seated", "DEMO cuff reading"),
            BpReading("demo-bp-2", now - 2 * day, 118, 76, 68, DataOrigin.CUFF_MANUAL, 248.0, "Left", "Seated", "DEMO cuff reading"),
            BpReading("demo-bp-3", now - 1 * day, 121, 79, 71, DataOrigin.CUFF_MANUAL, 243.0, "Left", "Seated", "DEMO cuff reading")
        )
        samples.forEach { addBpReading(context, it) }
        val cal = PatBpEstimator.calibrate(
            samples.map { BpCalibrationPoint(it.timestampEpochMs, it.systolicMmHg, it.diastolicMmHg, it.patMs!!) },
            nowEpochMs = now
        )
        if (cal != null) saveCalibration(context, cal)
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            _ecgSessions.value = emptyList()
            _bpReadings.value = emptyList()
            _calibration.value = null
            File(context.filesDir, ECG_FILE).delete()
            File(context.filesDir, BP_FILE).delete()
            File(context.filesDir, CAL_FILE).delete()
        }
    }

    private fun readText(file: File): String? =
        if (file.exists()) runCatching { file.readText() }.getOrNull() else null

    private fun writeAtomic(file: File, content: String) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(file)) {
            file.writeText(content)
            tmp.delete()
        }
    }
}

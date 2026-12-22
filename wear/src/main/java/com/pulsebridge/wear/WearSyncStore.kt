package com.pulsebridge.wear

import android.content.Context
import com.pulsebridge.core.BpCalibrationModel
import com.pulsebridge.core.EcgSession
import com.pulsebridge.core.SignalJsonCodec
import com.pulsebridge.core.SyncPaths
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * Persists the latest cuff calibration model synced from the OnePlus 13S and
 * delivers recorded ECG/PAT sessions via the Wear OS Wearable Data Layer API.
 */
object WearSyncStore {
    private const val CAL_FILE = "bp_calibration.json"
    private const val PENDING_FILE = "pending_sessions.json"

    fun saveCalibration(context: Context, model: BpCalibrationModel) {
        val f = File(context.filesDir, CAL_FILE)
        f.writeText(SignalJsonCodec.encodeCalibrationModel(model))
    }

    fun loadCalibration(context: Context): BpCalibrationModel? {
        val f = File(context.filesDir, CAL_FILE)
        if (!f.exists()) return null
        return runCatching { SignalJsonCodec.decodeCalibrationModel(f.readText()) }.getOrNull()
    }

    fun queueSession(context: Context, session: EcgSession) {
        val existing = loadPending(context).toMutableList()
        existing.removeAll { it.id == session.id }
        existing.add(session)
        File(context.filesDir, PENDING_FILE).writeText(SignalJsonCodec.encodeEcgList(existing))
    }

    fun loadPending(context: Context): List<EcgSession> {
        val f = File(context.filesDir, PENDING_FILE)
        if (!f.exists()) return emptyList()
        return runCatching { SignalJsonCodec.decodeEcgSessionList(f.readText()) }.getOrDefault(emptyList())
    }

    private fun clearPending(context: Context) {
        File(context.filesDir, PENDING_FILE).delete()
    }

    suspend fun sendSessionToPhone(context: Context, session: EcgSession): Result<Int> = runCatching {
        // MessageClient enforces a ~100 KB payload limit; send full 500 Hz metrics + compact waveform
        val wireSession = session.copy(
            samplesMv = com.pulsebridge.core.EcgAnalyzer.downsample(session.samplesMv, 2000),
            ppgSamples = com.pulsebridge.core.EcgAnalyzer.downsample(session.ppgSamples, 600),
            rPeakIndices = if (session.samplesMv.size > 2000 && session.samplesMv.isNotEmpty()) {
                val scale = 2000.0 / session.samplesMv.size
                session.rPeakIndices.map { (it * scale).toInt() }
            } else {
                session.rPeakIndices
            }
        )
        val payload = SignalJsonCodec.encodeEcgSession(wireSession).toByteArray(Charsets.UTF_8)
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        if (nodes.isEmpty()) {
            queueSession(context, wireSession)
            return@runCatching 0
        }
        var sentCount = 0
        for (node in nodes) {
            Wearable.getMessageClient(context)
                .sendMessage(node.id, SyncPaths.ECG_SESSION, payload)
                .await()
            sentCount++
        }
        // Flush any queued offline recordings
        val pending = loadPending(context)
        if (pending.isNotEmpty()) {
            for (queued in pending) {
                if (queued.id == session.id) continue
                val qBytes = SignalJsonCodec.encodeEcgSession(queued).toByteArray(Charsets.UTF_8)
                for (node in nodes) {
                    Wearable.getMessageClient(context)
                        .sendMessage(node.id, SyncPaths.ECG_SESSION, qBytes)
                        .await()
                }
            }
            clearPending(context)
        }
        sentCount
    }

    suspend fun connectedPhoneName(context: Context): String? = runCatching {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        nodes.firstOrNull()?.displayName
    }.getOrNull()
}

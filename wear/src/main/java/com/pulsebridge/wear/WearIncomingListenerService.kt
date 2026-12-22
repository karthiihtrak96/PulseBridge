package com.pulsebridge.wear

import com.pulsebridge.core.SignalJsonCodec
import com.pulsebridge.core.SyncPaths
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Listens for cuff-calibration model pushes and ping checks sent from the OnePlus 13S app.
 */
class WearIncomingListenerService : WearableListenerService() {

    private val scope = CoroutineScope(Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            SyncPaths.CALIBRATION_SYNC -> {
                val json = String(event.data, Charsets.UTF_8)
                runCatching { SignalJsonCodec.decodeCalibrationModel(json) }
                    .onSuccess { model -> WearSyncStore.saveCalibration(this, model) }
            }
            SyncPaths.PING -> {
                scope.launch {
                    runCatching {
                        Wearable.getMessageClient(this@WearIncomingListenerService)
                            .sendMessage(event.sourceNodeId, SyncPaths.PONG, "watch_ready".toByteArray())
                    }
                }
            }
        }
    }
}

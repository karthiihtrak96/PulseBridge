package com.pulsebridge.mobile

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pulsebridge.core.SignalJsonCodec
import com.pulsebridge.core.SyncPaths
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/**
 * Receives ECG & PAT recordings from the Galaxy Watch 8 even when the phone app is closed.
 */
class WearDataListenerService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            SyncPaths.ECG_SESSION -> {
                val json = String(event.data, Charsets.UTF_8)
                val session = runCatching { SignalJsonCodec.decodeEcgSession(json) }.getOrNull() ?: return
                PulseBridgeRepository.addEcgSession(this, session)
                val bpPart = if (session.estimatedSystolic != null && session.estimatedDiastolic != null) {
                    " · BP est. ${session.estimatedSystolic}/${session.estimatedDiastolic} mmHg"
                } else ""
                notifyUser(
                    title = "New Watch ECG: ${session.rhythmStatus.displayName}",
                    body = "${session.heartRateBpm} BPM · RMSSD ${session.rmssdMs.toInt()} ms$bpPart"
                )
            }
            SyncPaths.BP_READING -> {
                val json = String(event.data, Charsets.UTF_8)
                val reading = runCatching { SignalJsonCodec.decodeBpReading(json) }.getOrNull() ?: return
                PulseBridgeRepository.addBpReading(this, reading)
                notifyUser(
                    title = "New Watch BP Reading",
                    body = "${reading.systolicMmHg}/${reading.diastolicMmHg} mmHg · ${reading.pulseBpm} BPM"
                )
            }
            SyncPaths.PONG -> {
                notifyUser(
                    title = "Galaxy Watch 8 Connected",
                    body = "PulseBridge watch app responded over Wearable Data Layer."
                )
            }
        }
    }

    private fun notifyUser(title: String, body: String) {
        val channelId = "pulsebridge_sync"
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr != null) {
            val ch = NotificationChannel(
                channelId,
                "Watch Sync",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            mgr.createNotificationChannel(ch)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(this).notify((System.currentTimeMillis() and 0xFFFF).toInt(), notif)
    }
}

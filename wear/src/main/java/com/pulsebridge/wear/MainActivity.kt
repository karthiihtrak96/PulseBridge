package com.pulsebridge.wear

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.pulsebridge.core.BpCalibrationModel
import com.pulsebridge.core.DataOrigin
import com.pulsebridge.core.EcgAnalyzer
import com.pulsebridge.core.EcgSession
import com.pulsebridge.core.PatBpEstimator
import com.pulsebridge.core.RhythmStatus
import com.pulsebridge.core.WaveformGenerator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private val EcgGreen = Color(0xFF10B981)
private val BpAmber = Color(0xFFF59E0B)
private val SurfaceDark = Color(0xFF141C2B)
private val MutedText = Color(0xFF94A3B8)
private val AlertRed = Color(0xFFF43F5E)

private enum class WatchScreen { HOME, GUIDE, RECORDING, RESULT, STATUS }

class MainActivity : ComponentActivity() {

    private lateinit var sdkBridge: SamsungSensorSdkBridge
    private var sdkState by mutableStateOf(SamsungSensorSdkBridge.SdkState.AAR_MISSING)
    private var sdkMessage by mutableStateOf<String?>(null)
    private var hasPermissions by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasPermissions = results.values.any { it } || hasBodySensorsPermission()
        if (hasPermissions) {
            connectSdk()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        sdkBridge = SamsungSensorSdkBridge(this)
        sdkState = sdkBridge.state
        hasPermissions = hasBodySensorsPermission()
        if (hasPermissions && sdkBridge.isSdkPresent()) {
            connectSdk()
        }

        setContent {
            MaterialTheme {
                PulseBridgeWatchApp(
                    sdkBridge = sdkBridge,
                    sdkState = sdkState,
                    sdkMessage = sdkMessage,
                    hasPermissions = hasPermissions,
                    onRequestPermissions = { requestSensorPermissions() },
                    onReconnectSdk = { connectSdk() },
                    onHaptic = { vibratePulse() }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        sdkBridge.disconnect()
    }

    private fun requiredPermissions(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.BODY_SENSORS,
            Manifest.permission.ACTIVITY_RECOGNITION,
            "com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA"
        )
        if (Build.VERSION.SDK_INT >= 36) {
            list.add("android.permission.health.READ_HEART_RATE")
        }
        return list.toTypedArray()
    }

    private fun hasBodySensorsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestSensorPermissions() {
        permissionLauncher.launch(requiredPermissions())
    }

    private fun connectSdk() {
        sdkBridge.connect(this) { state, msg ->
            sdkState = state
            sdkMessage = msg
        }
    }

    @Suppress("DEPRECATION")
    private fun vibratePulse() {
        runCatching {
            val vib = getSystemService(VIBRATOR_SERVICE) as? Vibrator ?: return
            vib.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}

@Composable
private fun PulseBridgeWatchApp(
    sdkBridge: SamsungSensorSdkBridge,
    sdkState: SamsungSensorSdkBridge.SdkState,
    sdkMessage: String?,
    hasPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onReconnectSdk: () -> Unit,
    onHaptic: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    var screen by remember { mutableStateOf(WatchScreen.HOME) }
    var activeModeDemo by remember { mutableStateOf(false) }
    var focusBp by remember { mutableStateOf(false) }
    var lastSession by remember { mutableStateOf<EcgSession?>(null) }
    var syncStatus by remember { mutableStateOf("") }
    var phoneName by remember { mutableStateOf<String?>(null) }
    var calibration by remember { mutableStateOf<BpCalibrationModel?>(WearSyncStore.loadCalibration(context)) }
    var liveHrBpm by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        phoneName = WearSyncStore.connectedPhoneName(context)
        calibration = WearSyncStore.loadCalibration(context)
    }

    // Standard Android HR listener for quick live BPM on the watch home screen only.
    // Release it during ECG_ON_DEMAND recording to avoid BioActive sensor contention.
    DisposableEffect(hasPermissions, screen) {
        if (!hasPermissions || screen != WatchScreen.HOME) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(SensorManager::class.java)
        val hrSensor = sm?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val bpm = event?.values?.firstOrNull()?.toInt() ?: 0
                if (bpm in 30..220) liveHrBpm = bpm
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (hrSensor != null) {
            sm.registerListener(listener, hrSensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
        onDispose { sm?.unregisterListener(listener) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when (screen) {
            WatchScreen.HOME -> {
                TimeText()
                ScalingLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 28.dp, bottom = 24.dp, start = 12.dp, end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    item {
                        Text(
                            text = "PulseBridge",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = EcgGreen
                        )
                    }
                    item {
                        val badge = when (sdkState) {
                            SamsungSensorSdkBridge.SdkState.CONNECTED -> "SENSOR SDK READY"
                            SamsungSensorSdkBridge.SdkState.AAR_MISSING -> "DEMO MODE (NO SDK)"
                            else -> sdkState.name.replace('_', ' ')
                        }
                        Text(
                            text = if (liveHrBpm > 0) "$badge · $liveHrBpm BPM" else badge,
                            fontSize = 9.sp,
                            color = MutedText,
                            textAlign = TextAlign.Center
                        )
                    }
                    item {
                        Chip(
                            onClick = {
                                onHaptic()
                                activeModeDemo = sdkState != SamsungSensorSdkBridge.SdkState.CONNECTED
                                focusBp = false
                                screen = WatchScreen.GUIDE
                            },
                            label = {
                                Text(
                                    if (sdkState == SamsungSensorSdkBridge.SdkState.CONNECTED) "Record ECG (30s)"
                                    else "Demo ECG (30s)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            secondaryLabel = {
                                Text("500 Hz Lead I + HRV", fontSize = 9.sp, color = Color(0xFFD1FAE5))
                            },
                            colors = ChipDefaults.primaryChipColors(
                                backgroundColor = Color(0xFF065F46),
                                contentColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Chip(
                            onClick = {
                                onHaptic()
                                activeModeDemo = sdkState != SamsungSensorSdkBridge.SdkState.CONNECTED
                                focusBp = true
                                screen = WatchScreen.GUIDE
                            },
                            label = {
                                Text("Estimate BP (PAT)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            },
                            secondaryLabel = {
                                val calLabel = when {
                                    calibration == null -> "Needs cuff calibration"
                                    calibration!!.isExpired() -> "Calibration expired"
                                    else -> "${calibration!!.daysRemaining()}d left · Experimental"
                                }
                                Text(calLabel, fontSize = 9.sp, color = Color(0xFFFEF3C7))
                            },
                            colors = ChipDefaults.primaryChipColors(
                                backgroundColor = Color(0xFF78350F),
                                contentColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Chip(
                            onClick = { screen = WatchScreen.STATUS },
                            label = { Text("Watch Setup", fontSize = 12.sp) },
                            secondaryLabel = {
                                Text(
                                    phoneName?.let { "Linked: $it" } ?: "Open status & permissions",
                                    fontSize = 9.sp,
                                    color = MutedText
                                )
                            },
                            colors = ChipDefaults.secondaryChipColors(backgroundColor = SurfaceDark),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            WatchScreen.GUIDE -> {
                MeasurementGuideScreen(
                    focusBp = focusBp,
                    demoMode = activeModeDemo,
                    onStart = {
                        onHaptic()
                        screen = WatchScreen.RECORDING
                    },
                    onBack = { screen = WatchScreen.HOME }
                )
            }

            WatchScreen.RECORDING -> {
                RecordingScreen(
                    sdkBridge = sdkBridge,
                    demoMode = activeModeDemo,
                    focusBp = focusBp,
                    calibration = calibration,
                    onCancel = {
                        sdkBridge.stopTracking()
                        screen = WatchScreen.HOME
                    },
                    onComplete = { session ->
                        onHaptic()
                        lastSession = session
                        syncStatus = "Syncing to OnePlus..."
                        screen = WatchScreen.RESULT
                        scope.launch {
                            val res = WearSyncStore.sendSessionToPhone(context, session)
                            syncStatus = res.fold(
                                onSuccess = { count ->
                                    if (count > 0) "Synced to OnePlus 13S"
                                    else "Queued offline (phone disconnected)"
                                },
                                onFailure = { "Saved locally (${it.message})" }
                            )
                        }
                    }
                )
            }

            WatchScreen.RESULT -> {
                val s = lastSession
                ScalingLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 24.dp, bottom = 24.dp, start = 14.dp, end = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (s != null) {
                        item {
                            Text(
                                text = if (s.origin == DataOrigin.DEMO_SIMULATION) "DEMO RESULT" else "RECORDED",
                                fontSize = 9.sp,
                                color = if (s.origin == DataOrigin.DEMO_SIMULATION) BpAmber else EcgGreen,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        item {
                            Text(
                                text = if (focusBp && s.estimatedSystolic != null && s.estimatedDiastolic != null) {
                                    "${s.estimatedSystolic}/${s.estimatedDiastolic}"
                                } else {
                                    "${s.heartRateBpm} BPM"
                                },
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (focusBp) BpAmber else Color.White
                            )
                        }
                        item {
                            Text(
                                text = if (focusBp && s.estimatedSystolic != null) "mmHg (PAT Est.) · ${s.heartRateBpm} BPM"
                                else s.rhythmStatus.displayName,
                                fontSize = 11.sp,
                                color = when (s.rhythmStatus) {
                                    RhythmStatus.SINUS_RHYTHM -> EcgGreen
                                    RhythmStatus.POSSIBLE_AFIB, RhythmStatus.POOR_RECORDING -> AlertRed
                                    else -> BpAmber
                                },
                                textAlign = TextAlign.Center
                            )
                        }
                        if (s.rhythmStatus == RhythmStatus.POOR_RECORDING) {
                            item {
                                Text(
                                    text = "Snug band, rest arm flat, lightly touch top-right button & stay still.",
                                    fontSize = 9.sp,
                                    color = Color(0xFFFDE68A),
                                    textAlign = TextAlign.Center
                                )
                            }
                            item {
                                Text(
                                    text = "n=${s.samplesMv.size} · q=${(s.signalQualityScore * 100).toInt()}% · beats=${s.rPeakIndices.size}",
                                    fontSize = 8.sp,
                                    color = MutedText
                                )
                            }
                        } else {
                            item {
                                val patStr = s.patMedianMs?.let { String.format(Locale.US, "%.0f ms", it) } ?: "—"
                                Text(
                                    text = "RMSSD ${String.format(Locale.US, "%.0f", s.rmssdMs)}ms · PAT $patStr",
                                    fontSize = 9.sp,
                                    color = MutedText
                                )
                            }
                        }
                        if (focusBp && s.estimatedSystolic == null && s.rhythmStatus != RhythmStatus.POOR_RECORDING) {
                            item {
                                Text(
                                    text = "Calibrate with 3 cuff readings on OnePlus app to enable BP estimates.",
                                    fontSize = 9.sp,
                                    color = BpAmber,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        item {
                            Text(
                                text = syncStatus,
                                fontSize = 9.sp,
                                color = if (syncStatus.startsWith("Synced")) EcgGreen else MutedText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            if (s?.rhythmStatus == RhythmStatus.POOR_RECORDING) {
                                Button(
                                    onClick = { screen = WatchScreen.GUIDE },
                                    colors = ButtonDefaults.primaryButtonColors(backgroundColor = Color(0xFF065F46)),
                                    modifier = Modifier.size(width = 64.dp, height = 34.dp)
                                ) {
                                    Text("Retry", fontSize = 10.sp)
                                }
                            }
                            Button(
                                onClick = { screen = WatchScreen.HOME },
                                colors = ButtonDefaults.primaryButtonColors(backgroundColor = SurfaceDark),
                                modifier = Modifier.size(width = 64.dp, height = 34.dp)
                            ) {
                                Text("Done", fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            WatchScreen.STATUS -> {
                ScalingLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 24.dp, bottom = 24.dp, start = 14.dp, end = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    item { Text("Diagnostics", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                    item {
                        val ver = sdkBridge.platformVersion?.let { " (v$it)" } ?: ""
                        Text(
                            text = "Sensor SDK: $sdkState$ver",
                            fontSize = 10.sp,
                            color = if (sdkState == SamsungSensorSdkBridge.SdkState.CONNECTED) EcgGreen else BpAmber,
                            textAlign = TextAlign.Center
                        )
                    }
                    if (!sdkMessage.isNullOrBlank()) {
                        item {
                            Text(sdkMessage, fontSize = 9.sp, color = MutedText, textAlign = TextAlign.Center)
                        }
                    }
                    item {
                        Text(
                            text = "Permissions: ${if (hasPermissions) "Granted" else "Needed"}",
                            fontSize = 10.sp,
                            color = if (hasPermissions) EcgGreen else AlertRed
                        )
                    }
                    item {
                        Text(
                            text = "Phone: ${phoneName ?: "Not connected"}",
                            fontSize = 10.sp,
                            color = MutedText
                        )
                    }
                    item {
                        Text(
                            text = "Queued offline: ${WearSyncStore.loadPending(context).size}",
                            fontSize = 9.sp,
                            color = MutedText
                        )
                    }
                    item {
                        Chip(
                            onClick = { onRequestPermissions() },
                            label = { Text("Grant Sensors", fontSize = 11.sp) },
                            colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFF065F46)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (sdkBridge.isSdkPresent()) {
                        item {
                            Chip(
                                onClick = { onReconnectSdk() },
                                label = { Text("Reconnect SDK", fontSize = 11.sp) },
                                colors = ChipDefaults.secondaryChipColors(backgroundColor = SurfaceDark),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    item {
                        Button(
                            onClick = { screen = WatchScreen.HOME },
                            colors = ButtonDefaults.secondaryButtonColors(backgroundColor = SurfaceDark)
                        ) {
                            Text("Back", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordingScreen(
    sdkBridge: SamsungSensorSdkBridge,
    demoMode: Boolean,
    focusBp: Boolean,
    calibration: BpCalibrationModel?,
    onCancel: () -> Unit,
    onComplete: (EcgSession) -> Unit
) {
    val totalSec = 30
    val targetSamples = totalSec * 500
    var elapsedSec by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var leadOff by remember { mutableStateOf(true) }
    var lastLeadCode by remember { mutableIntStateOf(-1) }
    var totalPackets by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val rawEcg = remember { mutableStateListOf<Float>() }
    val rawPpg = remember { mutableStateListOf<Float>() }
    val previewTrace = remember { mutableStateListOf<Float>() }

    DisposableEffect(Unit) {
        onDispose { if (!demoMode) sdkBridge.stopTracking() }
    }

    LaunchedEffect(demoMode) {
        if (demoMode) {
            leadOff = false
            lastLeadCode = 0
            val synth = WaveformGenerator.generate(
                durationSec = totalSec,
                targetBpm = 70 + (System.currentTimeMillis() % 11).toInt(),
                irregularAfib = false,
                injectedPatMs = 238.0 + (System.currentTimeMillis() % 18).toDouble(),
                seed = System.currentTimeMillis()
            )
            val steps = 100
            val ecgStep = synth.ecgSamplesMv.size / steps
            val ppgStep = synth.ppgSamples.size / steps
            for (i in 0 until steps) {
                val eStart = i * ecgStep
                val eEnd = minOf(synth.ecgSamplesMv.size, eStart + ecgStep)
                for (j in eStart until eEnd) rawEcg.add(synth.ecgSamplesMv[j])

                val pStart = i * ppgStep
                val pEnd = minOf(synth.ppgSamples.size, pStart + ppgStep)
                for (j in pStart until pEnd) rawPpg.add(synth.ppgSamples[j])

                for (j in eStart until eEnd step 6) {
                    previewTrace.add(synth.ecgSamplesMv[j])
                    if (previewTrace.size > 120) previewTrace.removeAt(0)
                }

                progress = (i + 1).toFloat() / steps
                elapsedSec = ((i + 1) * totalSec) / steps
                delay(80)
            }
            onComplete(
                buildSession(
                    ecg = rawEcg.toFloatArray(),
                    ppg = rawPpg.toFloatArray(),
                    durationSec = totalSec,
                    origin = DataOrigin.DEMO_SIMULATION,
                    calibration = calibration
                )
            )
        } else {
            var hpPrevX = 0f
            var hpPrevY = 0f
            var wasLeadOff = true
            var previewTick = 0
            val started = sdkBridge.startEcgAndPpg(
                onBatch = { batch ->
                    if (batch.lastLeadCode >= 0) lastLeadCode = batch.lastLeadCode
                    totalPackets += batch.totalReceived
                    val nowLeadOff = batch.leadOff
                    // Reset DC blocker on fresh touch to prevent a tall startup jump
                    if (wasLeadOff && !nowLeadOff && batch.ecgMv.isNotEmpty()) {
                        hpPrevX = batch.ecgMv.first()
                        hpPrevY = 0f
                        previewTrace.clear()
                    }
                    wasLeadOff = nowLeadOff
                    leadOff = nowLeadOff
                    // Keep valid samples even if part of the batch flickered off
                    if (batch.ecgMv.isNotEmpty()) {
                        rawEcg.addAll(batch.ecgMv)
                        rawPpg.addAll(batch.ppgGreen)
                        for (sample in batch.ecgMv) {
                            // 1st-order high-pass DC blocker (~1.2 Hz cutoff at 500 Hz)
                            val y = sample - hpPrevX + 0.985f * hpPrevY
                            hpPrevX = sample
                            hpPrevY = y
                            if (previewTick % 5 == 0) {
                                previewTrace.add(y.coerceIn(-4f, 4f))
                                if (previewTrace.size > 120) previewTrace.removeAt(0)
                            }
                            previewTick++
                        }
                    }
                },
                onError = { err -> errorMsg = err }
            )
            if (!started) return@LaunchedEffect
            // Only complete once 30 seconds (15,000 valid samples) are recorded,
            // or user taps Stop. Pause progress whenever lead is off!
            while (rawEcg.size < targetSamples && errorMsg == null) {
                delay(200)
                progress = (rawEcg.size.toFloat() / targetSamples).coerceIn(0f, 1f)
                elapsedSec = (rawEcg.size / 500).coerceAtMost(totalSec)
            }
            sdkBridge.stopTracking()
            if (rawEcg.size >= 500) {
                onComplete(
                    buildSession(
                        ecg = rawEcg.toFloatArray(),
                        ppg = rawPpg.toFloatArray(),
                        durationSec = (rawEcg.size / 500).coerceAtLeast(1),
                        origin = DataOrigin.SAMSUNG_SENSOR_SDK,
                        calibration = calibration
                    )
                )
            }
        }
    }

    val ringColor = if (leadOff) AlertRed else if (focusBp) BpAmber else EcgGreen

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = progress,
            modifier = Modifier.fillMaxSize().padding(4.dp),
            indicatorColor = ringColor,
            trackColor = Color(0xFF1E293B),
            strokeWidth = 5.dp
        )

        // Visual marker pointing directly at Galaxy Watch 8's top-right (Home) electrode button
        Canvas(modifier = Modifier.fillMaxSize()) {
            val markerColor = if (leadOff) BpAmber else EcgGreen
            val cx = size.width * 0.875f
            val cy = size.height * 0.285f
            drawCircle(
                color = markerColor.copy(alpha = if (leadOff) 0.95f else 0.45f),
                radius = if (leadOff) 9f else 6f,
                center = Offset(cx, cy)
            )
            if (leadOff) {
                drawLine(
                    color = markerColor,
                    start = Offset(cx - 22f, cy + 12f),
                    end = Offset(cx - 8f, cy + 4f),
                    strokeWidth = 2.6f,
                    cap = StrokeCap.Round
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = when {
                        demoMode -> "DEMO · ${totalSec - elapsedSec}s"
                        rawEcg.isEmpty() && leadOff -> "Place finger ↗"
                        leadOff -> "Paused · ${totalSec - elapsedSec}s"
                        else -> "${totalSec - elapsedSec}s left"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = ringColor
                )
                Text(
                    text = when {
                        leadOff -> "Top-right button"
                        rawEcg.size < 1000 -> "Hold still · settling"
                        else -> "Don't move or talk"
                    },
                    fontSize = 8.5.sp,
                    color = if (leadOff) BpAmber else MutedText
                )
            }

            // Auto-scaling live ECG sweep canvas
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(Color(0xFF0A0F18), RoundedCornerShape(8.dp))
                    .padding(vertical = 4.dp)
            ) {
                if (previewTrace.size >= 2) {
                    val mean = previewTrace.average().toFloat()
                    val devs = FloatArray(previewTrace.size) { kotlin.math.abs(previewTrace[it] - mean) }
                    devs.sort()
                    val p95 = devs[(devs.size * 0.95).toInt().coerceIn(0, devs.size - 1)]
                    val scaleRef = p95.coerceAtLeast(0.18f) * 1.35f
                    val path = Path()
                    val stepX = size.width / (previewTrace.size - 1).coerceAtLeast(1)
                    val midY = size.height / 2f
                    val scaleY = (size.height * 0.40f) / scaleRef
                    previewTrace.forEachIndexed { idx, v ->
                        val x = idx * stepX
                        val y = (midY - (v - mean) * scaleY).coerceIn(2f, size.height - 2f)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = ringColor, style = Stroke(width = 2.2f, cap = StrokeCap.Round))
                } else {
                    drawLine(
                        color = MutedText.copy(alpha = 0.4f),
                        start = Offset(0f, size.height / 2f),
                        end = Offset(size.width, size.height / 2f),
                        strokeWidth = 1.5f
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = when {
                        errorMsg != null -> errorMsg!!
                        leadOff && rawEcg.isEmpty() -> "Lightly touch ↗ button"
                        leadOff -> "Contact lost — touch ↗"
                        demoMode -> "Simulating ECG + PPG"
                        else -> "Recording · Keep still"
                    },
                    fontSize = 9.5.sp,
                    color = if (leadOff || errorMsg != null) AlertRed else EcgGreen,
                    textAlign = TextAlign.Center
                )
                if (!demoMode) {
                    Text(
                        text = "lead=$lastLeadCode · valid=${rawEcg.size} · raw=$totalPackets",
                        fontSize = 7.5.sp,
                        color = MutedText.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.Center) {
                    Button(
                        onClick = onCancel,
                        colors = ButtonDefaults.secondaryButtonColors(backgroundColor = SurfaceDark),
                        modifier = Modifier.size(width = 64.dp, height = 28.dp)
                    ) {
                        Text("Stop", fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MeasurementGuideScreen(
    focusBp: Boolean,
    demoMode: Boolean,
    onStart: () -> Unit,
    onBack: () -> Unit
) {
    val accent = if (focusBp) BpAmber else EcgGreen
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 20.dp, bottom = 22.dp, start = 14.dp, end = 14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Text(
                text = when {
                    demoMode && focusBp -> "BP Demo Guide"
                    demoMode -> "ECG Demo Guide"
                    focusBp -> "Prepare BP (PAT)"
                    else -> "Prepare ECG (30s)"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
        // Simple watch diagram pointing to the top-right (Home) electrode button
        item {
            Canvas(modifier = Modifier.size(width = 88.dp, height = 46.dp)) {
                val cx = size.width * 0.46f
                val cy = size.height * 0.52f
                val r = 18.dp.toPx()
                // Watch strap hints
                drawLine(Color(0xFF334155), Offset(cx, 0f), Offset(cx, cy - r), strokeWidth = 14f)
                drawLine(Color(0xFF334155), Offset(cx, cy + r), Offset(cx, size.height), strokeWidth = 14f)
                // Watch body
                drawCircle(Color(0xFF1E293B), radius = r, center = Offset(cx, cy))
                drawCircle(Color(0xFF0A0F18), radius = r - 3f, center = Offset(cx, cy))
                // Top-right button (Home key) highlighted
                val bx = cx + r * 0.85f
                val by = cy - r * 0.55f
                drawCircle(accent, radius = 5.5f, center = Offset(bx, by))
                // Arrow pointing from right to the top-right button
                drawLine(accent, Offset(size.width - 6f, by - 4f), Offset(bx + 7f, by), strokeWidth = 2.6f, cap = StrokeCap.Round)
                drawCircle(accent, radius = 2.5f, center = Offset(size.width - 5f, by - 4f))
            }
        }
        item {
            Text(
                text = if (focusBp) {
                    "1. Rest quietly for 5 min\n2. Snug watch at heart level\n3. Lightly touch top-right button"
                } else {
                    "1. Snug watch on wrist skin\n2. Rest forearm flat on table\n3. Touch top-right button (don't press)"
                },
                fontSize = 9.5.sp,
                color = Color(0xFFE2E8F0),
                textAlign = TextAlign.Center,
                lineHeight = 13.sp
            )
        }
        item {
            Text(
                text = "Keep both hands touching · don't talk",
                fontSize = 8.5.sp,
                color = MutedText,
                textAlign = TextAlign.Center
            )
        }
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.secondaryButtonColors(backgroundColor = SurfaceDark),
                    modifier = Modifier.size(width = 52.dp, height = 34.dp)
                ) {
                    Text("Back", fontSize = 9.sp)
                }
                Button(
                    onClick = onStart,
                    colors = ButtonDefaults.primaryButtonColors(
                        backgroundColor = if (focusBp) Color(0xFF92400E) else Color(0xFF065F46),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.size(width = 76.dp, height = 34.dp)
                ) {
                    Text("Start", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun buildSession(
    ecg: FloatArray,
    ppg: FloatArray,
    durationSec: Int,
    origin: DataOrigin,
    calibration: BpCalibrationModel?,
    ecgSampleRateHz: Int = 500
): EcgSession {
    val analysis = EcgAnalyzer.analyze(ecg, sampleRateHz = ecgSampleRateHz, mainsFrequencyHz = 50)
    // Galaxy Watch 8 SDK may deliver EcgSet.PPG_GREEN at 100 Hz or duplicated alongside 500 Hz ECG.
    // Infer the effective PPG rate from the sample-count ratio so PAT timing stays exact.
    val inferredPpgFs = if (ecg.isNotEmpty() && ppg.size >= 30) {
        val ratio = ppg.size.toDouble() / ecg.size.toDouble()
        (ecgSampleRateHz * ratio).toInt().coerceIn(20, 500)
    } else {
        100
    }
    val patMs = PatBpEstimator.extractMedianPatMs(
        rPeakIndices = analysis.rPeakIndices,
        ecgSampleRateHz = ecgSampleRateHz,
        ppgSamples = ppg,
        ppgSampleRateHz = inferredPpgFs
    )
    val estBp = if (patMs != null && calibration != null && !calibration.isExpired()) {
        PatBpEstimator.estimate(patMs, calibration)
    } else null

    return EcgSession(
        id = "ecg-${UUID.randomUUID().toString().take(8)}",
        timestampEpochMs = System.currentTimeMillis(),
        durationSec = durationSec,
        sampleRateHz = ecgSampleRateHz,
        ppgSampleRateHz = inferredPpgFs,
        origin = origin,
        wrist = "Left",
        samplesMv = analysis.filteredSamplesMv.toList(),
        ppgSamples = ppg.toList(),
        rPeakIndices = analysis.rPeakIndices,
        heartRateBpm = analysis.heartRateBpm,
        sdnnMs = analysis.sdnnMs,
        rmssdMs = analysis.rmssdMs,
        pnn50Percent = analysis.pnn50Percent,
        signalQualityScore = analysis.signalQualityScore,
        rhythmStatus = analysis.rhythmStatus,
        patMedianMs = patMs,
        estimatedSystolic = estBp?.first,
        estimatedDiastolic = estBp?.second
    )
}

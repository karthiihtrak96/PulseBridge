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
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
import kotlin.math.abs

// Samsung One UI 8 Watch / Samsung Health Monitor Palette
private val OneUiBg = Color(0xFF000000)
private val OneUiCard = Color(0xFF17191E)
private val OneUiCardElevated = Color(0xFF1F232B)
private val OneUiBorder = Color(0xFF2B313D)
private val OneUiGreen = Color(0xFF00D47E)
private val OneUiGreenBg = Color(0xFF07291D)
private val OneUiCoral = Color(0xFFFF4D67)
private val OneUiCoralBg = Color(0xFF2E1219)
private val OneUiBlue = Color(0xFF3E91FF)
private val OneUiAmber = Color(0xFFFFB020)
private val OneUiText = Color(0xFFF5F7FA)
private val OneUiSub = Color(0xFF9AA4B2)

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

    private fun hasBodySensorsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) ==
            PackageManager.PERMISSION_GRANTED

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
            vib.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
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

    // Standard Android HR listener active only on HOME to avoid BioActive sensor contention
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

    Box(modifier = Modifier.fillMaxSize().background(OneUiBg)) {
        when (screen) {
            WatchScreen.HOME -> {
                TimeText()
                ScalingLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 24.dp, bottom = 24.dp, start = 12.dp, end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PulseEmblem(sizeDp = 30, color = OneUiGreen)
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "PulseBridge",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OneUiText,
                                letterSpacing = 0.2.sp
                            )
                            val (statusText, statusColor) = when (sdkState) {
                                SamsungSensorSdkBridge.SdkState.CONNECTED -> "Ready" to OneUiGreen
                                SamsungSensorSdkBridge.SdkState.CONNECTING -> "Connecting…" to OneUiBlue
                                SamsungSensorSdkBridge.SdkState.AAR_MISSING -> "Demo mode" to OneUiAmber
                                else -> sdkState.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() } to OneUiAmber
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(top = 1.dp)
                            ) {
                                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                                Text(
                                    text = if (liveHrBpm > 0) "$statusText · $liveHrBpm bpm" else statusText,
                                    fontSize = 10.sp,
                                    color = OneUiSub
                                )
                            }
                        }
                    }

                    // ECG Action Pill (One UI style)
                    item {
                        OneUiActionPill(
                            title = if (sdkState == SamsungSensorSdkBridge.SdkState.CONNECTED) "ECG" else "ECG Demo",
                            subtitle = "30s rhythm · HRV",
                            accent = OneUiGreen,
                            iconBg = OneUiGreenBg,
                            isBp = false,
                            onClick = {
                                onHaptic()
                                activeModeDemo = sdkState != SamsungSensorSdkBridge.SdkState.CONNECTED
                                focusBp = false
                                screen = WatchScreen.GUIDE
                            }
                        )
                    }

                    // Blood Pressure Action Pill (One UI style)
                    item {
                        val calLabel = when {
                            calibration == null -> "Calibrate on phone"
                            calibration!!.isExpired() -> "Recalibrate needed"
                            else -> "PAT · ${calibration!!.daysRemaining()}d left"
                        }
                        OneUiActionPill(
                            title = "Blood pressure",
                            subtitle = calLabel,
                            accent = OneUiCoral,
                            iconBg = OneUiCoralBg,
                            isBp = true,
                            onClick = {
                                onHaptic()
                                activeModeDemo = sdkState != SamsungSensorSdkBridge.SdkState.CONNECTED
                                focusBp = true
                                screen = WatchScreen.GUIDE
                            }
                        )
                    }

                    // Status & Settings Pill
                    item {
                        Chip(
                            onClick = { screen = WatchScreen.STATUS },
                            label = {
                                Text(
                                    "Watch & sync",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = OneUiText
                                )
                            },
                            secondaryLabel = {
                                Text(
                                    phoneName?.let { "$it · linked" } ?: "Permissions & status",
                                    fontSize = 10.sp,
                                    color = OneUiSub
                                )
                            },
                            colors = ChipDefaults.secondaryChipColors(backgroundColor = OneUiCard),
                            border = ChipDefaults.chipBorder(borderStroke = BorderStroke(1.dp, OneUiBorder)),
                            shape = RoundedCornerShape(26.dp),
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
                        syncStatus = "Syncing to phone…"
                        screen = WatchScreen.RESULT
                        scope.launch {
                            val res = WearSyncStore.sendSessionToPhone(context, session)
                            syncStatus = res.fold(
                                onSuccess = { count ->
                                    if (count > 0) "Synced to ${phoneName ?: "OnePlus 13s"}"
                                    else "Saved offline · sync pending"
                                },
                                onFailure = { "Saved locally" }
                            )
                        }
                    }
                )
            }

            WatchScreen.RESULT -> {
                ResultScreen(
                    session = lastSession,
                    focusBp = focusBp,
                    syncStatus = syncStatus,
                    onRetry = { screen = WatchScreen.GUIDE },
                    onDone = { screen = WatchScreen.HOME }
                )
            }

            WatchScreen.STATUS -> {
                DiagnosticsScreen(
                    sdkBridge = sdkBridge,
                    sdkState = sdkState,
                    sdkMessage = sdkMessage,
                    hasPermissions = hasPermissions,
                    phoneName = phoneName,
                    queuedCount = WearSyncStore.loadPending(context).size,
                    onRequestPermissions = onRequestPermissions,
                    onReconnectSdk = onReconnectSdk,
                    onBack = { screen = WatchScreen.HOME }
                )
            }
        }
    }
}

@Composable
private fun OneUiActionPill(
    title: String,
    subtitle: String,
    accent: Color,
    iconBg: Color,
    isBp: Boolean,
    onClick: () -> Unit
) {
    Chip(
        onClick = onClick,
        icon = {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                if (isBp) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val w = size.width
                        val h = size.height
                        val p = Path().apply {
                            moveTo(w * 0.5f, h * 0.1f)
                            cubicTo(w * 0.18f, h * 0.45f, w * 0.14f, h * 0.72f, w * 0.5f, h * 0.9f)
                            cubicTo(w * 0.86f, h * 0.72f, w * 0.82f, h * 0.45f, w * 0.5f, h * 0.1f)
                            close()
                        }
                        drawPath(p, color = accent, style = Stroke(width = 2.4f, join = StrokeJoin.Round))
                    }
                } else {
                    Canvas(modifier = Modifier.size(17.dp)) {
                        val w = size.width
                        val h = size.height
                        val p = Path().apply {
                            moveTo(0f, h * 0.55f)
                            lineTo(w * 0.25f, h * 0.55f)
                            lineTo(w * 0.38f, h * 0.22f)
                            lineTo(w * 0.54f, h * 0.85f)
                            lineTo(w * 0.68f, h * 0.4f)
                            lineTo(w * 0.78f, h * 0.55f)
                            lineTo(w, h * 0.55f)
                        }
                        drawPath(p, color = accent, style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
        },
        label = {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = OneUiText)
        },
        secondaryLabel = {
            Text(subtitle, fontSize = 10.sp, color = OneUiSub)
        },
        colors = ChipDefaults.secondaryChipColors(backgroundColor = OneUiCard),
        border = ChipDefaults.chipBorder(borderStroke = BorderStroke(1.dp, accent.copy(alpha = 0.28f))),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun PulseEmblem(sizeDp: Int, color: Color) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.4f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size((sizeDp * 0.58f).dp)) {
            val w = size.width
            val h = size.height
            val p = Path().apply {
                moveTo(0f, h * 0.55f)
                lineTo(w * 0.22f, h * 0.55f)
                lineTo(w * 0.36f, h * 0.2f)
                lineTo(w * 0.52f, h * 0.88f)
                lineTo(w * 0.68f, h * 0.42f)
                lineTo(w * 0.78f, h * 0.55f)
                lineTo(w, h * 0.55f)
            }
            drawPath(p, color = color, style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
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
    val accent = if (focusBp) OneUiCoral else OneUiGreen
    val pulse by rememberInfiniteTransition(label = "guide").animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )

    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 20.dp, bottom = 22.dp, start = 14.dp, end = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Text(
                text = when {
                    demoMode && focusBp -> "BP demo guide"
                    demoMode -> "ECG demo guide"
                    focusBp -> "Blood pressure"
                    else -> "Prepare ECG"
                },
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
        }
        // Cushion-bezel Galaxy Watch 8 diagram pointing to top-right Home button
        item {
            Canvas(modifier = Modifier.size(width = 96.dp, height = 50.dp)) {
                val cx = size.width * 0.44f
                val cy = size.height * 0.5f
                val sq = 38.dp.toPx()
                drawLine(Color(0xFF2B313D), Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 14f)
                drawRoundRect(
                    color = Color(0xFF252A34),
                    topLeft = Offset(cx - sq / 2f, cy - sq / 2f),
                    size = Size(sq, sq),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                )
                drawCircle(Color(0xFF06080C), radius = sq * 0.41f, center = Offset(cx, cy))
                // Top-right Home electrode button
                val bx = cx + sq * 0.51f
                val by = cy - sq * 0.24f
                drawCircle(accent.copy(alpha = pulse * 0.35f), radius = 11f, center = Offset(bx, by))
                drawCircle(accent, radius = 5.5f, center = Offset(bx, by))
                // Finger pointer line
                drawLine(accent, Offset(size.width - 6f, by - 6f), Offset(bx + 8f, by - 1f), strokeWidth = 2.8f, cap = StrokeCap.Round)
                drawCircle(accent, radius = 3.2f, center = Offset(size.width - 5f, by - 6f))
            }
        }
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(OneUiCard)
                    .border(1.dp, OneUiBorder, RoundedCornerShape(18.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (focusBp) {
                        "1. Rest quietly 5 min\n2. Watch at heart level\n3. Lightly touch ↗ button"
                    } else {
                        "1. Snug watch on wrist\n2. Rest forearm flat\n3. Touch ↗ button lightly"
                    },
                    fontSize = 10.sp,
                    color = OneUiText,
                    lineHeight = 14.sp,
                    textAlign = TextAlign.Start
                )
            }
        }
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.secondaryButtonColors(backgroundColor = OneUiCard),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.size(width = 56.dp, height = 34.dp)
                ) {
                    Text("Back", fontSize = 10.sp, color = OneUiSub)
                }
                Button(
                    onClick = onStart,
                    colors = ButtonDefaults.primaryButtonColors(
                        backgroundColor = accent,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.size(width = 80.dp, height = 34.dp)
                ) {
                    Text("Start", fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                    if (wasLeadOff && !nowLeadOff && batch.ecgMv.isNotEmpty()) {
                        hpPrevX = batch.ecgMv.first()
                        hpPrevY = 0f
                        previewTrace.clear()
                    }
                    wasLeadOff = nowLeadOff
                    leadOff = nowLeadOff
                    if (batch.ecgMv.isNotEmpty()) {
                        rawEcg.addAll(batch.ecgMv)
                        rawPpg.addAll(batch.ppgGreen)
                        for (sample in batch.ecgMv) {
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

    val accent = if (leadOff) OneUiCoral else if (focusBp) OneUiCoral else OneUiGreen
    val pulse by rememberInfiniteTransition(label = "rec").animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(750, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "recPulse"
    )

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = progress,
            modifier = Modifier.fillMaxSize().padding(4.dp),
            indicatorColor = accent,
            trackColor = Color(0xFF1A1F28),
            strokeWidth = 5.dp
        )

        // Pulsing physical Home-button bezel marker at 2 o'clock
        Canvas(modifier = Modifier.fillMaxSize()) {
            val markerColor = if (leadOff) OneUiAmber else OneUiGreen
            val cx = size.width * 0.875f
            val cy = size.height * 0.285f
            drawCircle(markerColor.copy(alpha = pulse * 0.35f), radius = 14f, center = Offset(cx, cy))
            drawCircle(markerColor, radius = if (leadOff) 7f else 5f, center = Offset(cx, cy))
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = when {
                        demoMode -> "${totalSec - elapsedSec}s · DEMO"
                        rawEcg.isEmpty() && leadOff -> "Touch ↗ button"
                        leadOff -> "Paused · ${totalSec - elapsedSec}s"
                        else -> "${totalSec - elapsedSec}s"
                    },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (leadOff) OneUiAmber else OneUiText
                )
                Text(
                    text = when {
                        leadOff -> "Lightly rest finger"
                        rawEcg.size < 1000 -> "Hold still · settling"
                        else -> "Don't move or talk"
                    },
                    fontSize = 9.sp,
                    color = OneUiSub
                )
            }

            // One UI ECG Grid + Live DC-Blocked Sweep
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF0A0D12))
                    .border(1.dp, OneUiBorder, RoundedCornerShape(10.dp))
            ) {
                // Subtle clinical baseline grid
                val gridStep = 14f
                var gx = gridStep
                while (gx < size.width) {
                    drawLine(Color(0xFF172124), Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 0.7f)
                    gx += gridStep
                }
                drawLine(Color(0xFF203034), Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 1f)

                if (previewTrace.size >= 2) {
                    val mean = previewTrace.average().toFloat()
                    val devs = FloatArray(previewTrace.size) { abs(previewTrace[it] - mean) }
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
                    drawPath(path, color = accent, style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (!demoMode) {
                    Text(
                        text = if (errorMsg != null) errorMsg!! else "lead=$lastLeadCode · ${rawEcg.size / 500}s / ${totalSec}s",
                        fontSize = 8.5.sp,
                        color = if (errorMsg != null) OneUiCoral else OneUiSub
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onCancel,
                    colors = ButtonDefaults.secondaryButtonColors(backgroundColor = OneUiCardElevated),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.size(width = 68.dp, height = 28.dp)
                ) {
                    Text("Stop", fontSize = 10.sp, color = OneUiText)
                }
            }
        }
    }
}

@Composable
private fun ResultScreen(
    session: EcgSession?,
    focusBp: Boolean,
    syncStatus: String,
    onRetry: () -> Unit,
    onDone: () -> Unit
) {
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 22.dp, bottom = 22.dp, start = 14.dp, end = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (session != null) {
            val badgeColor = when (session.rhythmStatus) {
                RhythmStatus.SINUS_RHYTHM -> OneUiGreen
                RhythmStatus.POSSIBLE_AFIB, RhythmStatus.POOR_RECORDING -> OneUiCoral
                else -> OneUiAmber
            }
            item {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(badgeColor.copy(alpha = 0.16f))
                        .border(1.dp, badgeColor.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (session.origin == DataOrigin.DEMO_SIMULATION) "DEMO · ${session.rhythmStatus.displayName}"
                        else session.rhythmStatus.displayName,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeColor
                    )
                }
            }
            item {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (focusBp && session.estimatedSystolic != null && session.estimatedDiastolic != null) {
                            "${session.estimatedSystolic}/${session.estimatedDiastolic}"
                        } else {
                            "${session.heartRateBpm}"
                        },
                        fontSize = 30.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = OneUiText
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = if (focusBp && session.estimatedSystolic != null) "mmHg" else "bpm",
                        fontSize = 12.sp,
                        color = OneUiSub,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
            }
            if (session.rhythmStatus == RhythmStatus.POOR_RECORDING) {
                item {
                    Text(
                        text = "Rest arm flat, snug band & keep finger steady.",
                        fontSize = 9.5.sp,
                        color = OneUiAmber,
                        textAlign = TextAlign.Center
                    )
                }
                item {
                    Text(
                        text = "q=${(session.signalQualityScore * 100).toInt()}% · beats=${session.rPeakIndices.size}",
                        fontSize = 8.5.sp,
                        color = OneUiSub
                    )
                }
            } else {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(OneUiCard)
                            .border(1.dp, OneUiBorder, RoundedCornerShape(16.dp))
                            .padding(vertical = 6.dp, horizontal = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("RMSSD", fontSize = 8.sp, color = OneUiSub)
                            Text("${String.format(Locale.US, "%.0f", session.rmssdMs)} ms", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OneUiText)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("PAT", fontSize = 8.sp, color = OneUiSub)
                            val patStr = session.patMedianMs?.let { "${String.format(Locale.US, "%.0f", it)} ms" } ?: "—"
                            Text(patStr, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OneUiText)
                        }
                    }
                }
            }
            item {
                Text(
                    text = if (syncStatus.startsWith("Synced")) "✓ $syncStatus" else syncStatus,
                    fontSize = 9.5.sp,
                    color = if (syncStatus.startsWith("Synced")) OneUiGreen else OneUiSub,
                    textAlign = TextAlign.Center
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 2.dp)) {
                if (session?.rhythmStatus == RhythmStatus.POOR_RECORDING) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.primaryButtonColors(backgroundColor = OneUiGreen, contentColor = Color.Black),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.size(width = 64.dp, height = 34.dp)
                    ) {
                        Text("Retry", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Button(
                    onClick = onDone,
                    colors = ButtonDefaults.primaryButtonColors(backgroundColor = OneUiCardElevated, contentColor = OneUiText),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.size(width = 72.dp, height = 34.dp)
                ) {
                    Text("Done", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsScreen(
    sdkBridge: SamsungSensorSdkBridge,
    sdkState: SamsungSensorSdkBridge.SdkState,
    sdkMessage: String?,
    hasPermissions: Boolean,
    phoneName: String?,
    queuedCount: Int,
    onRequestPermissions: () -> Unit,
    onReconnectSdk: () -> Unit,
    onBack: () -> Unit
) {
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 22.dp, bottom = 22.dp, start = 14.dp, end = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item { Text("Watch & sync", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = OneUiText) }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(OneUiCard)
                    .border(1.dp, OneUiBorder, RoundedCornerShape(18.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                val ver = sdkBridge.platformVersion?.let { " v$it" } ?: ""
                DiagRow("SDK", "${sdkState.name}$ver", if (sdkState == SamsungSensorSdkBridge.SdkState.CONNECTED) OneUiGreen else OneUiAmber)
                DiagRow("Sensors", if (hasPermissions) "Granted" else "Needed", if (hasPermissions) OneUiGreen else OneUiCoral)
                DiagRow("Phone", phoneName ?: "Not linked", if (phoneName != null) OneUiGreen else OneUiSub)
                DiagRow("Offline", "$queuedCount queued", OneUiSub)
            }
        }
        if (!sdkMessage.isNullOrBlank()) {
            item { Text(sdkMessage, fontSize = 9.sp, color = OneUiSub, textAlign = TextAlign.Center) }
        }
        item {
            Chip(
                onClick = onRequestPermissions,
                label = { Text("Grant sensors", fontSize = 11.sp, fontWeight = FontWeight.Medium) },
                colors = ChipDefaults.primaryChipColors(backgroundColor = OneUiGreen, contentColor = Color.Black),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (sdkBridge.isSdkPresent()) {
            item {
                Chip(
                    onClick = onReconnectSdk,
                    label = { Text("Reconnect SDK", fontSize = 11.sp, color = OneUiText) },
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = OneUiCard),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        item {
            Button(
                onClick = onBack,
                colors = ButtonDefaults.secondaryButtonColors(backgroundColor = OneUiCardElevated),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.size(width = 72.dp, height = 32.dp)
            ) {
                Text("Back", fontSize = 10.sp, color = OneUiText)
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String, valueColor: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 9.5.sp, color = OneUiSub)
        Text(value, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = valueColor)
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
    val inferredPpgFs = if (ecg.isNotEmpty() && ppg.size >= 30) {
        val ratio = ppg.size.toDouble() / ecg.size.toDouble()
        (ecgSampleRateHz * ratio).toInt().coerceIn(20, 500)
    } else 100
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

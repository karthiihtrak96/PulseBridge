package com.pulsebridge.mobile

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulsebridge.core.BpCalibrationModel
import com.pulsebridge.core.BpCalibrationPoint
import com.pulsebridge.core.BpReading
import com.pulsebridge.core.DataOrigin
import com.pulsebridge.core.EcgSession
import com.pulsebridge.core.PatBpEstimator
import com.pulsebridge.core.RhythmStatus
import com.pulsebridge.mobile.ui.BpTrendChart
import com.pulsebridge.mobile.ui.EcgWaveformStrip
import com.pulsebridge.mobile.ui.PbColors
import com.pulsebridge.mobile.ui.PulseBridgeTheme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PulseBridgeRepository.init(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            PulseBridgeTheme {
                PulseBridgePhoneApp()
            }
        }
    }
}

private val fmtDate = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PulseBridgePhoneApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val ecgSessions by PulseBridgeRepository.ecgSessions.collectAsState()
    val bpReadings by PulseBridgeRepository.bpReadings.collectAsState()
    val calibration by PulseBridgeRepository.calibration.collectAsState()

    var currentTab by remember { mutableIntStateOf(0) }
    var watchName by remember { mutableStateOf<String?>(null) }
    var watchStatusMsg by remember { mutableStateOf<String?>(null) }

    var selectedEcg by remember { mutableStateOf<EcgSession?>(null) }
    var showLogBpDialog by remember { mutableStateOf(false) }
    var showCalibrationDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        watchName = PulseBridgeRepository.connectedWatchName(context)
    }

    Scaffold(
        containerColor = PbColors.Background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(PbColors.EcgGreenSoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.MonitorHeart,
                                contentDescription = null,
                                tint = PbColors.EcgGreen,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Health Monitor", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = PbColors.TextPrimary)
                            Text("PulseBridge · Galaxy Watch 8", fontSize = 11.sp, color = PbColors.TextSecondary)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PbColors.Background)
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = PbColors.Surface,
                tonalElevation = 0.dp
            ) {
                val items = listOf(
                    Triple(0, "Home", Icons.Rounded.Home),
                    Triple(1, "ECG", Icons.Rounded.MonitorHeart),
                    Triple(2, "BP", Icons.Rounded.Favorite),
                    Triple(3, "Watch", Icons.Rounded.Settings)
                )
                items.forEach { (idx, label, icon) ->
                    NavigationBarItem(
                        selected = currentTab == idx,
                        onClick = { currentTab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, fontSize = 11.sp, fontWeight = if (currentTab == idx) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = PbColors.EcgGreen,
                            selectedTextColor = PbColors.EcgGreen,
                            unselectedIconColor = PbColors.TextMuted,
                            unselectedTextColor = PbColors.TextMuted,
                            indicatorColor = PbColors.EcgGreenSoft
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (currentTab) {
                0 -> OverviewTab(
                    watchName = watchName,
                    latestEcg = ecgSessions.firstOrNull(),
                    latestBp = bpReadings.firstOrNull(),
                    calibration = calibration,
                    onPingWatch = {
                        scope.launch {
                            val res = PulseBridgeRepository.pingWatch(context)
                            watchStatusMsg = res.getOrElse { it.message }
                            watchName = PulseBridgeRepository.connectedWatchName(context)
                        }
                    },
                    onOpenEcg = { selectedEcg = it },
                    onLogBp = { showLogBpDialog = true },
                    onCalibrate = { showCalibrationDialog = true },
                    onAddDemo = {
                        PulseBridgeRepository.addDemoSession(context, irregular = false)
                        if (bpReadings.isEmpty()) PulseBridgeRepository.addDemoCuffReadings(context)
                    },
                    statusBanner = watchStatusMsg
                )
                1 -> EcgTab(
                    sessions = ecgSessions,
                    onSelect = { selectedEcg = it },
                    onAddSinusDemo = { PulseBridgeRepository.addDemoSession(context, irregular = false) },
                    onAddAfibDemo = { PulseBridgeRepository.addDemoSession(context, irregular = true) }
                )
                2 -> BpTab(
                    readings = bpReadings,
                    calibration = calibration,
                    onLogCuff = { showLogBpDialog = true },
                    onOpenCalibration = { showCalibrationDialog = true },
                    onAddDemoCuff = { PulseBridgeRepository.addDemoCuffReadings(context) },
                    onDeleteReading = { PulseBridgeRepository.deleteBpReading(context, it) }
                )
                3 -> SetupTab(
                    watchName = watchName,
                    watchStatusMsg = watchStatusMsg,
                    onPingWatch = {
                        scope.launch {
                            val res = PulseBridgeRepository.pingWatch(context)
                            watchStatusMsg = res.getOrElse { it.message }
                            watchName = PulseBridgeRepository.connectedWatchName(context)
                        }
                    },
                    onClearData = { PulseBridgeRepository.clearAll(context) }
                )
            }
        }
    }

    selectedEcg?.let { session ->
        EcgDetailSheet(
            session = session,
            onDismiss = { selectedEcg = null },
            onSaveNote = { note, symptoms ->
                PulseBridgeRepository.updateEcgNote(context, session.id, note, symptoms)
                selectedEcg = session.copy(note = note, symptoms = symptoms)
            },
            onExportPdf = { ReportExporter.shareEcgPdf(context, session) },
            onExportCsv = { ReportExporter.shareEcgCsv(context, session) },
            onDelete = {
                PulseBridgeRepository.deleteEcgSession(context, session.id)
                selectedEcg = null
            }
        )
    }

    if (showLogBpDialog) {
        LogCuffBpDialog(
            onDismiss = { showLogBpDialog = false },
            onSave = { sys, dia, pulse, arm, posture, note ->
                PulseBridgeRepository.addBpReading(
                    context,
                    BpReading(
                        id = "bp-${UUID.randomUUID().toString().take(8)}",
                        timestampEpochMs = System.currentTimeMillis(),
                        systolicMmHg = sys,
                        diastolicMmHg = dia,
                        pulseBpm = pulse,
                        origin = DataOrigin.CUFF_MANUAL,
                        arm = arm,
                        posture = posture,
                        note = note
                    )
                )
                showLogBpDialog = false
            }
        )
    }

    if (showCalibrationDialog) {
        CalibrationWizardDialog(
            recentEcgSessions = ecgSessions.filter { it.patMedianMs != null },
            onDismiss = { showCalibrationDialog = false },
            onComplete = { model ->
                PulseBridgeRepository.saveCalibration(context, model)
                showCalibrationDialog = false
                scope.launch {
                    val pushed = PulseBridgeRepository.pushCalibrationToWatch(context, model)
                    watchStatusMsg = pushed.fold(
                        onSuccess = { n ->
                            if (n > 0) "Calibration saved & synced to Galaxy Watch 8"
                            else "Calibration saved locally (watch disconnected)"
                        },
                        onFailure = { "Calibration saved locally (${it.message})" }
                    )
                }
            }
        )
    }
}

@Composable
private fun OverviewTab(
    watchName: String?,
    latestEcg: EcgSession?,
    latestBp: BpReading?,
    calibration: BpCalibrationModel?,
    onPingWatch: () -> Unit,
    onOpenEcg: (EcgSession) -> Unit,
    onLogBp: () -> Unit,
    onCalibrate: () -> Unit,
    onAddDemo: () -> Unit,
    statusBanner: String?
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (watchName != null) PbColors.EcgGreen else PbColors.BpAmber)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                watchName ?: "Waiting for Galaxy Watch 8",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PbColors.TextPrimary
                            )
                            Text(
                                statusBanner ?: if (watchName != null) "Wearable Data Layer ready"
                                else "Install PulseBridge watch APK & pair via Galaxy Wearable",
                                fontSize = 11.sp,
                                color = PbColors.TextSecondary
                            )
                        }
                    }
                    IconButton(onClick = onPingWatch) {
                        Icon(Icons.Rounded.Watch, contentDescription = "Ping watch", tint = PbColors.EcgGreen)
                    }
                }
            }
        }

        // Latest ECG Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().clickable(enabled = latestEcg != null) {
                    latestEcg?.let(onOpenEcg)
                }
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("LATEST ECG", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PbColors.EcgGreen)
                        if (latestEcg != null) {
                            BadgePill(
                                text = if (latestEcg.origin == DataOrigin.DEMO_SIMULATION) "DEMO" else "WATCH",
                                color = if (latestEcg.origin == DataOrigin.DEMO_SIMULATION) PbColors.BpAmber else PbColors.EcgGreen
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (latestEcg != null) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("${latestEcg.heartRateBpm}", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = PbColors.TextPrimary)
                            Text(" BPM", fontSize = 14.sp, color = PbColors.TextSecondary, modifier = Modifier.padding(bottom = 6.dp))
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                latestEcg.rhythmStatus.displayName,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = rhythmColor(latestEcg.rhythmStatus),
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        EcgWaveformStrip(
                            samplesMv = latestEcg.samplesMv,
                            rPeakIndices = latestEcg.rPeakIndices,
                            height = 100.dp,
                            scrollable = false
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MiniStat("SDNN", "${String.format(Locale.US, "%.0f", latestEcg.sdnnMs)} ms")
                            MiniStat("RMSSD", "${String.format(Locale.US, "%.0f", latestEcg.rmssdMs)} ms")
                            MiniStat("PAT", latestEcg.patMedianMs?.let { "${String.format(Locale.US, "%.0f", it)} ms" } ?: "—")
                            MiniStat("Quality", "${(latestEcg.signalQualityScore * 100).toInt()}%")
                        }
                    } else {
                        Text("No ECG recordings yet.", fontSize = 14.sp, color = PbColors.TextSecondary)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Record a 30s trace on your Galaxy Watch 8, or tap Load Demo below to preview waveforms.",
                            fontSize = 12.sp,
                            color = PbColors.TextMuted
                        )
                    }
                }
            }
        }

        // Latest BP Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("BLOOD PRESSURE", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PbColors.BpAmber)
                        val calText = when {
                            calibration == null -> "Uncalibrated"
                            calibration.isExpired() -> "Recalibrate now"
                            else -> "Calibrated · ${calibration.daysRemaining()}d left"
                        }
                        BadgePill(
                            text = calText,
                            color = if (calibration != null && !calibration.isExpired()) PbColors.EcgGreen else PbColors.BpAmber
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (latestBp != null) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                "${latestBp.systolicMmHg}/${latestBp.diastolicMmHg}",
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                                color = PbColors.TextPrimary
                            )
                            Text(" mmHg", fontSize = 14.sp, color = PbColors.TextSecondary, modifier = Modifier.padding(bottom = 6.dp))
                        }
                        Text(
                            "${latestBp.category.label} · ${latestBp.origin.label} · ${fmtDate.format(Date(latestBp.timestampEpochMs))}",
                            fontSize = 12.sp,
                            color = PbColors.TextSecondary
                        )
                    } else {
                        Text("No blood pressure readings yet.", fontSize = 14.sp, color = PbColors.TextSecondary)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onLogBp,
                            colors = ButtonDefaults.buttonColors(containerColor = PbColors.BpAmber, contentColor = Color.Black),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Log Cuff BP", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onCalibrate,
                            border = BorderStroke(1.dp, PbColors.Border),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp), tint = PbColors.TextPrimary)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Calibrate", fontSize = 12.sp, color = PbColors.TextPrimary)
                        }
                    }
                }
            }
        }

        // Quick demo preview & disclaimer
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onAddDemo,
                    border = BorderStroke(1.dp, PbColors.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Load Demo ECG + Cuff Calibration Sample", fontSize = 12.sp, color = PbColors.TextSecondary)
                }
            }
        }

        item {
            SafetyDisclaimerCard()
        }
    }
}

@Composable
private fun EcgTab(
    sessions: List<EcgSession>,
    onSelect: (EcgSession) -> Unit,
    onAddSinusDemo: () -> Unit,
    onAddAfibDemo: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onAddSinusDemo,
                    border = BorderStroke(1.dp, PbColors.EcgGreen.copy(alpha = 0.5f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+ Demo Sinus", fontSize = 12.sp, color = PbColors.EcgGreen)
                }
                OutlinedButton(
                    onClick = onAddAfibDemo,
                    border = BorderStroke(1.dp, PbColors.BpAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+ Demo Irregular", fontSize = 12.sp, color = PbColors.BpAmber)
                }
            }
        }
        if (sessions.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.MonitorHeart, contentDescription = null, tint = PbColors.TextMuted, modifier = Modifier.size(36.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("No ECG strips yet", color = PbColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Record from Galaxy Watch 8 or try one of the demo traces above.",
                            color = PbColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
        items(sessions, key = { it.id }) { s ->
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().clickable { onSelect(s) }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(s.rhythmStatus.displayName, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = rhythmColor(s.rhythmStatus))
                        Text("${s.heartRateBpm} BPM", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = PbColors.TextPrimary)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "${fmtDate.format(Date(s.timestampEpochMs))} · ${s.origin.label}",
                        fontSize = 11.sp,
                        color = PbColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    EcgWaveformStrip(samplesMv = s.samplesMv, rPeakIndices = s.rPeakIndices, height = 64.dp, showPeaks = false)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("RMSSD ${String.format(Locale.US, "%.0f", s.rmssdMs)} ms", fontSize = 11.sp, color = PbColors.TextMuted)
                        val pat = s.patMedianMs?.let { "PAT ${String.format(Locale.US, "%.0f", it)} ms" } ?: "No PAT"
                        Text(pat, fontSize = 11.sp, color = PbColors.TextMuted)
                        if (s.estimatedSystolic != null && s.estimatedDiastolic != null) {
                            Text("Est. ${s.estimatedSystolic}/${s.estimatedDiastolic}", fontSize = 11.sp, color = PbColors.BpAmber)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BpTab(
    readings: List<BpReading>,
    calibration: BpCalibrationModel?,
    onLogCuff: () -> Unit,
    onOpenCalibration: () -> Unit,
    onAddDemoCuff: () -> Unit,
    onDeleteReading: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("BP Trend (mmHg)", fontWeight = FontWeight.Bold, color = PbColors.TextPrimary, fontSize = 14.sp)
                        Text("Dashed: 120 / 80", fontSize = 11.sp, color = PbColors.TextMuted)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    BpTrendChart(readings = readings)
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onLogCuff,
                    colors = ButtonDefaults.buttonColors(containerColor = PbColors.BpAmber, contentColor = Color.Black),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+ Log Cuff", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onOpenCalibration,
                    colors = ButtonDefaults.buttonColors(containerColor = PbColors.SurfaceHigh, contentColor = PbColors.TextPrimary),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("3-Pt Calibrate", fontSize = 12.sp)
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.SurfaceHigh),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    val calSummary = if (calibration != null) {
                        val state = if (calibration.isExpired()) "EXPIRED — Recalibrate" else "Active (${calibration.daysRemaining()} days remaining)"
                        "PAT Calibration: $state · Mode: ${calibration.mode} · Ref ${String.format(Locale.US, "%.0f", calibration.referenceSys)}/${String.format(Locale.US, "%.0f", calibration.referenceDia)} @ ${String.format(Locale.US, "%.0f", calibration.referencePatMs)} ms"
                    } else {
                        "Not calibrated yet. Take 3 paired upper-arm cuff + watch ECG/PAT readings within 80–170 / 50–110 mmHg to unlock experimental BP estimates."
                    }
                    Text(calSummary, fontSize = 11.5.sp, color = PbColors.TextSecondary)
                    if (readings.isEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(onClick = onAddDemoCuff, contentPadding = PaddingValues(0.dp)) {
                            Text("Load 3 demo cuff readings & calibrate", fontSize = 12.sp, color = PbColors.BpAmber)
                        }
                    }
                }
            }
        }

        items(readings, key = { it.id }) { r ->
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${r.systolicMmHg}/${r.diastolicMmHg}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PbColors.TextPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            BadgePill(
                                text = when (r.origin) {
                                    DataOrigin.CUFF_MANUAL -> "CUFF"
                                    DataOrigin.DEMO_SIMULATION -> "DEMO EST."
                                    DataOrigin.SAMSUNG_SENSOR_SDK -> "WATCH EST."
                                },
                                color = if (r.origin == DataOrigin.CUFF_MANUAL) PbColors.InfoBlue else PbColors.BpAmber
                            )
                        }
                        Text(
                            "${r.category.label} · ${r.pulseBpm} BPM · ${r.arm} / ${r.posture}",
                            fontSize = 12.sp,
                            color = PbColors.TextSecondary
                        )
                        Text(
                            buildString {
                                append(fmtDate.format(Date(r.timestampEpochMs)))
                                r.patMs?.let { append(" · PAT ${String.format(Locale.US, "%.0f", it)} ms") }
                                if (r.note.isNotBlank()) append(" · ${r.note}")
                            },
                            fontSize = 11.sp,
                            color = PbColors.TextMuted
                        )
                    }
                    IconButton(onClick = { onDeleteReading(r.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = PbColors.TextMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupTab(
    watchName: String?,
    watchStatusMsg: String?,
    onPingWatch: () -> Unit,
    onClearData: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Galaxy Watch 8 + OnePlus 13S Setup", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = PbColors.TextPrimary)
                    SetupStep("1", "Install Both APKs", "Install PulseBridge phone APK on your OnePlus 13S and watch APK on your Galaxy Watch 8 via Wireless ADB (both share package com.pulsebridge.health for Wearable sync).")
                    SetupStep("2", "Enable Health Platform Dev Mode", "On Galaxy Watch 8: Settings → Apps → Health Platform (or Samsung Health Sensor Service) → tap Version 10× → turn on Developer Mode so your own app can read raw sensors without a Samsung partner key.")
                    SetupStep("3", "Add Samsung Health Sensor SDK .aar", "Download samsung-health-sensor-api-*.aar from developer.samsung.com/health/sensor, place it in wear/libs/, and rebuild the watch APK to unlock live 500 Hz ECG + 100 Hz PPG.")
                    SetupStep("4", "Calibrate Blood Pressure (28-day cycle)", "Because Samsung's proprietary BP model stays locked inside Samsung Health Monitor, PulseBridge estimates BP experimentally via Pulse Arrival Time (ECG R-peak → PPG upstroke) calibrated against 3 upper-arm cuff readings.")
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PbColors.Surface),
                border = BorderStroke(1.dp, PbColors.Border),
                shape = RoundedCornerShape(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Watch Connection", fontWeight = FontWeight.SemiBold, color = PbColors.TextPrimary)
                        Text(watchStatusMsg ?: (watchName ?: "Not detected yet"), fontSize = 12.sp, color = PbColors.TextSecondary)
                    }
                    Button(
                        onClick = onPingWatch,
                        colors = ButtonDefaults.buttonColors(containerColor = PbColors.EcgGreen, contentColor = Color.Black)
                    ) {
                        Text("Ping", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        item { SafetyDisclaimerCard() }

        item {
            OutlinedButton(
                onClick = onClearData,
                border = BorderStroke(1.dp, PbColors.AlertRed.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Clear Local Recordings", color = PbColors.AlertRed)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EcgDetailSheet(
    session: EcgSession,
    onDismiss: () -> Unit,
    onSaveNote: (String, List<String>) -> Unit,
    onExportPdf: () -> Unit,
    onExportCsv: () -> Unit,
    onDelete: () -> Unit
) {
    var noteText by remember(session.id) { mutableStateOf(session.note) }
    var selectedSymptoms by remember(session.id) { mutableStateOf(session.symptoms.toSet()) }
    val allSymptoms = listOf("None", "Palpitations", "Dizziness", "Fatigue", "Shortness of breath", "Chest discomfort")

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = PbColors.Surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(session.rhythmStatus.displayName, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = rhythmColor(session.rhythmStatus))
                    Text("${fmtDate.format(Date(session.timestampEpochMs))} · ${session.origin.label}", fontSize = 11.5.sp, color = PbColors.TextSecondary)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = PbColors.AlertRed)
                }
            }
            Text(session.rhythmStatus.summary, fontSize = 12.sp, color = PbColors.TextSecondary)

            Text("Scrollable Lead-I ECG (amber dots = detected R-peaks)", fontSize = 11.sp, color = PbColors.TextMuted)
            EcgWaveformStrip(
                samplesMv = session.samplesMv,
                rPeakIndices = session.rPeakIndices,
                height = 155.dp,
                scrollable = true
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiniStat("HR", "${session.heartRateBpm} BPM")
                MiniStat("SDNN", "${String.format(Locale.US, "%.1f", session.sdnnMs)} ms")
                MiniStat("RMSSD", "${String.format(Locale.US, "%.1f", session.rmssdMs)} ms")
                MiniStat("pNN50", "${String.format(Locale.US, "%.1f", session.pnn50Percent)}%")
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiniStat("Quality", "${(session.signalQualityScore * 100).toInt()}%")
                MiniStat("PAT", session.patMedianMs?.let { "${String.format(Locale.US, "%.1f", it)} ms" } ?: "—")
                MiniStat(
                    "Est. BP",
                    if (session.estimatedSystolic != null && session.estimatedDiastolic != null)
                        "${session.estimatedSystolic}/${session.estimatedDiastolic}"
                    else "—"
                )
                MiniStat("Wrist", session.wrist)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onExportPdf,
                    colors = ButtonDefaults.buttonColors(containerColor = PbColors.EcgGreen, contentColor = Color.Black),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export PDF", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onExportCsv,
                    border = BorderStroke(1.dp, PbColors.Border),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = PbColors.TextPrimary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export CSV", fontSize = 12.sp, color = PbColors.TextPrimary)
                }
            }

            Text("Symptoms", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PbColors.TextPrimary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                allSymptoms.take(3).forEach { sym ->
                    FilterChip(
                        selected = selectedSymptoms.contains(sym),
                        onClick = {
                            selectedSymptoms = if (selectedSymptoms.contains(sym)) selectedSymptoms - sym else selectedSymptoms + sym
                        },
                        label = { Text(sym, fontSize = 11.sp) }
                    )
                }
            }

            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                label = { Text("Personal note") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2
            )

            Button(
                onClick = {
                    onSaveNote(noteText, selectedSymptoms.toList())
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = PbColors.SurfaceHigh, contentColor = PbColors.TextPrimary),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Note & Close")
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun LogCuffBpDialog(
    onDismiss: () -> Unit,
    onSave: (sys: Int, dia: Int, pulse: Int, arm: String, posture: String, note: String) -> Unit
) {
    var sys by remember { mutableStateOf("120") }
    var dia by remember { mutableStateOf("80") }
    var pulse by remember { mutableStateOf("72") }
    var arm by remember { mutableStateOf("Left") }
    var posture by remember { mutableStateOf("Seated") }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PbColors.Surface,
        title = { Text("Log Upper-Arm Cuff BP", color = PbColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = sys, onValueChange = { sys = it }, label = { Text("Systolic") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f), singleLine = true
                    )
                    OutlinedTextField(
                        value = dia, onValueChange = { dia = it }, label = { Text("Diastolic") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f), singleLine = true
                    )
                }
                OutlinedTextField(
                    value = pulse, onValueChange = { pulse = it }, label = { Text("Pulse (BPM)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Left", "Right").forEach { a ->
                        FilterChip(selected = arm == a, onClick = { arm = a }, label = { Text(a) })
                    }
                    listOf("Seated", "Standing").forEach { p ->
                        FilterChip(selected = posture == p, onClick = { posture = p }, label = { Text(p) })
                    }
                }
                OutlinedTextField(
                    value = note, onValueChange = { note = it }, label = { Text("Note (optional)") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                if (error != null) Text(error!!, color = PbColors.AlertRed, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val s = sys.toIntOrNull()
                    val d = dia.toIntOrNull()
                    val p = pulse.toIntOrNull() ?: 70
                    if (s == null || d == null || s !in 60..240 || d !in 35..160 || s <= d) {
                        error = "Enter valid Systolic (60–240) > Diastolic (35–160)"
                        return@Button
                    }
                    onSave(s, d, p, arm, posture, note)
                },
                colors = ButtonDefaults.buttonColors(containerColor = PbColors.BpAmber, contentColor = Color.Black)
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CalibrationWizardDialog(
    recentEcgSessions: List<EcgSession>,
    onDismiss: () -> Unit,
    onComplete: (BpCalibrationModel) -> Unit
) {
    val defaultPat1 = recentEcgSessions.getOrNull(0)?.patMedianMs?.let { String.format(Locale.US, "%.0f", it) } ?: "240"
    val defaultPat2 = recentEcgSessions.getOrNull(1)?.patMedianMs?.let { String.format(Locale.US, "%.0f", it) } ?: "246"
    val defaultPat3 = recentEcgSessions.getOrNull(2)?.patMedianMs?.let { String.format(Locale.US, "%.0f", it) } ?: "234"

    var s1 by remember { mutableStateOf("122") }; var d1 by remember { mutableStateOf("79") }; var p1 by remember { mutableStateOf(defaultPat1) }
    var s2 by remember { mutableStateOf("118") }; var d2 by remember { mutableStateOf("76") }; var p2 by remember { mutableStateOf(defaultPat2) }
    var s3 by remember { mutableStateOf("126") }; var d3 by remember { mutableStateOf("82") }; var p3 by remember { mutableStateOf(defaultPat3) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PbColors.Surface,
        title = { Text("3-Point Cuff Calibration", color = PbColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Take 3 upper-arm cuff readings within 30 min while wearing your Galaxy Watch 8 on the opposite wrist. Valid range: SBP 80–170, DBP 50–110 mmHg.",
                    fontSize = 11.5.sp,
                    color = PbColors.TextSecondary
                )
                CalRow("1", s1, { s1 = it }, d1, { d1 = it }, p1, { p1 = it })
                CalRow("2", s2, { s2 = it }, d2, { d2 = it }, p2, { p2 = it })
                CalRow("3", s3, { s3 = it }, d3, { d3 = it }, p3, { p3 = it })
                if (error != null) Text(error!!, color = PbColors.AlertRed, fontSize = 11.5.sp)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val now = System.currentTimeMillis()
                    val pts = listOf(
                        Triple(s1.toIntOrNull(), d1.toIntOrNull(), p1.toDoubleOrNull()),
                        Triple(s2.toIntOrNull(), d2.toIntOrNull(), p2.toDoubleOrNull()),
                        Triple(s3.toIntOrNull(), d3.toIntOrNull(), p3.toDoubleOrNull())
                    ).mapNotNull { (s, d, p) ->
                        if (s != null && d != null && p != null) BpCalibrationPoint(now, s, d, p) else null
                    }
                    val model = PatBpEstimator.calibrate(pts, now)
                    if (model == null) {
                        error = "All 3 rows need SBP 80–170, DBP 50–110, pulse pressure ≥20, and PAT 130–440 ms."
                        return@Button
                    }
                    onComplete(model)
                },
                colors = ButtonDefaults.buttonColors(containerColor = PbColors.EcgGreen, contentColor = Color.Black)
            ) { Text("Calibrate & Sync") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CalRow(
    idx: String,
    sys: String, onSys: (String) -> Unit,
    dia: String, onDia: (String) -> Unit,
    pat: String, onPat: (String) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("#$idx", fontSize = 12.sp, color = PbColors.TextMuted, modifier = Modifier.width(20.dp))
        OutlinedTextField(value = sys, onValueChange = onSys, label = { Text("SYS", fontSize = 10.sp) }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(value = dia, onValueChange = onDia, label = { Text("DIA", fontSize = 10.sp) }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(value = pat, onValueChange = onPat, label = { Text("PAT", fontSize = 10.sp) }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
}

@Composable
private fun BadgePill(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column {
        Text(label, fontSize = 10.sp, color = PbColors.TextMuted)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PbColors.TextPrimary)
    }
}

@Composable
private fun SetupStep(number: String, title: String, detail: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier.size(22.dp).clip(CircleShape).background(PbColors.EcgGreenSoft),
            contentAlignment = Alignment.Center
        ) {
            Text(number, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PbColors.EcgGreen)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PbColors.TextPrimary)
            Text(detail, fontSize = 11.5.sp, color = PbColors.TextSecondary)
        }
    }
}

@Composable
private fun SafetyDisclaimerCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1F160C)),
        border = BorderStroke(1.dp, PbColors.BpAmber.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(
            text = "Wellness & Research Disclaimer: PulseBridge is a personal companion app, not a cleared medical device. Rhythm labels and PAT-based blood pressure estimates cannot detect heart attacks or replace a validated upper-arm cuff or physician advice.",
            fontSize = 11.sp,
            color = Color(0xFFFDE68A),
            modifier = Modifier.padding(12.dp)
        )
    }
}

private fun rhythmColor(status: RhythmStatus): Color = when (status) {
    RhythmStatus.SINUS_RHYTHM -> PbColors.EcgGreen
    RhythmStatus.POSSIBLE_AFIB, RhythmStatus.POOR_RECORDING -> PbColors.AlertRed
    else -> PbColors.BpAmber
}

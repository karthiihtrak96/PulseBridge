package com.pulsebridge.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pulsebridge.core.BpReading
import kotlin.math.max

/**
 * Renders a Lead-I single-channel ECG strip over a clinical millimeter grid
 * with optional R-peak markers and horizontal scrolling for full 30-second inspection.
 */
@Composable
fun EcgWaveformStrip(
    samplesMv: List<Float>,
    rPeakIndices: List<Int> = emptyList(),
    height: Dp = 140.dp,
    scrollable: Boolean = false,
    strokeColor: Color = PbColors.EcgGreen,
    showPeaks: Boolean = true,
    modifier: Modifier = Modifier
) {
    val contentModifier = if (scrollable) {
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0A0D12))
            .horizontalScroll(rememberScrollState())
    } else {
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0A0D12))
    }

    val canvasModifier = if (scrollable) {
        Modifier.width(1200.dp).height(height)
    } else {
        Modifier.fillMaxWidth().height(height)
    }

    Box(modifier = contentModifier) {
        Canvas(modifier = canvasModifier) {
            val w = size.width
            val h = size.height

            // Samsung Health Monitor inspired subtle clinical grid
            val minorStep = 14f
            var x = 0f
            var idx = 0
            while (x <= w) {
                drawLine(
                    color = if (idx % 5 == 0) Color(0xFF281C22) else Color(0xFF171318),
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = if (idx % 5 == 0) 1.2f else 0.7f
                )
                x += minorStep
                idx++
            }
            var y = 0f
            idx = 0
            while (y <= h) {
                drawLine(
                    color = if (idx % 5 == 0) Color(0xFF281C22) else Color(0xFF171318),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = if (idx % 5 == 0) 1.2f else 0.7f
                )
                y += minorStep
                idx++
            }

            if (samplesMv.size < 2) return@Canvas
            val midY = h * 0.56f
            val displaySamples = if (!scrollable && samplesMv.size > 400) {
                samplesMv.take(400)
            } else {
                samplesMv
            }
            // Robust auto-scaling so real 0.6 mV Galaxy Watch 8 QRS waves look crisp
            val devs = FloatArray(displaySamples.size) { kotlin.math.abs(displaySamples[it]) }
            devs.sort()
            val p98 = devs[(devs.size * 0.98).toInt().coerceIn(0, devs.size - 1)]
            val scaleRef = p98.coerceAtLeast(0.45f) * 1.25f
            val scaleY = (h * 0.42f) / scaleRef
            val stepX = w / (displaySamples.size - 1).coerceAtLeast(1)

            val path = Path()
            displaySamples.forEachIndexed { i, mv ->
                val px = i * stepX
                val py = (midY - mv * scaleY).coerceIn(4f, h - 4f)
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(
                path = path,
                color = strokeColor,
                style = Stroke(width = if (scrollable) 2.3f else 2.0f, cap = StrokeCap.Round)
            )

            if (showPeaks) {
                for (pk in rPeakIndices) {
                    if (pk in displaySamples.indices) {
                        val px = pk * stepX
                        val py = (midY - displaySamples[pk] * scaleY).coerceIn(4f, h - 4f)
                        drawCircle(
                            color = PbColors.CautionAmber,
                            radius = if (scrollable) 4.4f else 3.2f,
                            center = Offset(px, py)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Blood pressure trend chart displaying vertical systolic-to-diastolic range stems
 * with dashed 120 / 80 mmHg reference lines.
 */
@Composable
fun BpTrendChart(
    readings: List<BpReading>,
    modifier: Modifier = Modifier
) {
    val ordered = readings.sortedBy { it.timestampEpochMs }.takeLast(14)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(175.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0E1522))
    ) {
        val padL = 18f
        val padR = 18f
        val padT = 18f
        val padB = 22f
        val chartW = size.width - padL - padR
        val chartH = size.height - padT - padB
        val minVal = 50f
        val maxVal = 175f

        fun yFor(mmHg: Float): Float {
            val frac = ((mmHg - minVal) / (maxVal - minVal)).coerceIn(0f, 1f)
            return padT + chartH * (1f - frac)
        }

        // Reference dashed lines at 120 (SBP) and 80 (DBP)
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
        drawLine(
            color = PbColors.BpAmber.copy(alpha = 0.4f),
            start = Offset(padL, yFor(120f)),
            end = Offset(size.width - padR, yFor(120f)),
            strokeWidth = 1.4f,
            pathEffect = dash
        )
        drawLine(
            color = PbColors.EcgGreen.copy(alpha = 0.4f),
            start = Offset(padL, yFor(80f)),
            end = Offset(size.width - padR, yFor(80f)),
            strokeWidth = 1.4f,
            pathEffect = dash
        )

        if (ordered.isEmpty()) return@Canvas
        val count = max(1, ordered.size)
        val stepX = if (count == 1) 0f else chartW / (count - 1)

        ordered.forEachIndexed { idx, r ->
            val x = if (count == 1) size.width / 2f else padL + idx * stepX
            val ySys = yFor(r.systolicMmHg.toFloat())
            val yDia = yFor(r.diastolicMmHg.toFloat())
            val isElevated = r.systolicMmHg >= 130 || r.diastolicMmHg >= 80
            val stemColor = if (isElevated) PbColors.AlertRed else PbColors.BpAmber

            drawLine(
                color = stemColor.copy(alpha = 0.55f),
                start = Offset(x, ySys),
                end = Offset(x, yDia),
                strokeWidth = 6f,
                cap = StrokeCap.Round
            )
            drawCircle(color = stemColor, radius = 6.5f, center = Offset(x, ySys))
            drawCircle(color = PbColors.InfoBlue, radius = 5.5f, center = Offset(x, yDia))
        }
    }
}

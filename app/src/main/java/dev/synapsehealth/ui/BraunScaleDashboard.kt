package dev.synapsehealth.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.synapsehealth.data.local.StoredScaleMeasurement
import dev.synapsehealth.home.HomeDesignTokens
import dev.synapsehealth.home.ScaleWeighingState
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.delay

private val Paper = Color(HomeDesignTokens.PAPER)
private val Stone = Color(HomeDesignTokens.STONE)
private val StoneDeep = Color(HomeDesignTokens.STONE_DEEP)
private val Ink = Color(HomeDesignTokens.INK)
private val InkSoft = Color(HomeDesignTokens.INK_SOFT)
private val Graphite = Color(HomeDesignTokens.GRAPHITE)
private val Hairline = Color(HomeDesignTokens.HAIRLINE)
private val Signal = Color(HomeDesignTokens.SIGNAL)
private val AmberHold = Color(HomeDesignTokens.AMBER_HOLD)

@Composable
fun BraunScaleDashboard(
    state: ScaleWeighingState,
    latestRecord: StoredScaleMeasurement?,
    previousRecord: StoredScaleMeasurement?,
    bleStatusText: String,
    bleStatusActive: Boolean,
    isForeground: Boolean,
    healthConnectDestinationId: String,
    onWeightClick: () -> Unit,
    onUndo: () -> Unit,
    onConfirmAnomaly: () -> Unit,
    onDiscardAnomaly: () -> Unit,
    onToggleTrend: () -> Unit,
    onRetryWrite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zone = ZoneId.systemDefault()
    val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
    val dateFmt = DateTimeFormatter.ofPattern("MM-dd")

    val latestWeight = latestRecord?.measurement?.weightKg
    val targetWeight = when (state) {
        ScaleWeighingState.Idle -> latestWeight
        is ScaleWeighingState.WeighingLive -> state.weightKg
        is ScaleWeighingState.WeightLockedWaitImpedance -> state.weightKg
        is ScaleWeighingState.PendingCommit -> state.weightKg
        is ScaleWeighingState.AnomalyConfirm -> state.weightKg
        is ScaleWeighingState.Syncing -> state.weightKg
        is ScaleWeighingState.Success -> state.weightKg
        is ScaleWeighingState.Error -> state.weightKg
    }
    val animatedWeight by animateFloatAsState(
        targetValue = targetWeight?.toFloat() ?: 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 170f),
        label = "scaleWeight",
    )
    val hasWeight = targetWeight != null
    val displayWeight = if (hasWeight) animatedWeight.toDouble() else 0.0
    val weightText = String.format(Locale.US, "%.2f", displayWeight)
    val intPart = if (hasWeight) weightText.substringBefore('.') else "--"
    val decPart = if (hasWeight) "." + weightText.substringAfter('.') else ".--"

    val fatValue: String
    val fatSubNote: String
    when (state) {
        is ScaleWeighingState.WeightLockedWaitImpedance -> {
            fatValue = "--.-%"
            fatSubNote = "测算阻抗..."
        }
        is ScaleWeighingState.PendingCommit -> {
            fatValue = state.bodyFatPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--.-%"
            fatSubNote = if (state.bodyFatPercent != null) "生物电阻" else "仅体重"
        }
        is ScaleWeighingState.AnomalyConfirm -> {
            fatValue = state.bodyFatPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--.-%"
            fatSubNote = "待确认"
        }
        is ScaleWeighingState.Syncing -> {
            fatValue = state.bodyFatPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--.-%"
            fatSubNote = "写入中"
        }
        is ScaleWeighingState.Success -> {
            fatValue = state.bodyFatPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--.-%"
            fatSubNote = "生物电阻"
        }
        is ScaleWeighingState.Error -> {
            fatValue = state.bodyFatPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--.-%"
            fatSubNote = "待重试"
        }
        else -> {
            fatValue = latestRecord?.measurement?.bodyFatPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--.-%"
            fatSubNote = if (latestRecord != null) "生物电阻" else "等待上秤"
        }
    }

    val deltaText = when (state) {
        is ScaleWeighingState.PendingCommit -> formatDelta(state.deltaKg)
        is ScaleWeighingState.AnomalyConfirm -> formatDelta(state.deltaKg)
        is ScaleWeighingState.Syncing -> formatDelta(state.deltaKg)
        is ScaleWeighingState.Success -> formatDelta(state.deltaKg)
        is ScaleWeighingState.Error -> formatDelta(state.deltaKg)
        else -> {
            if (latestWeight != null && previousRecord != null) {
                formatDelta(latestWeight - previousRecord.measurement.weightKg)
            } else {
                "--"
            }
        }
    }
    val deltaSub = when {
        state is ScaleWeighingState.AnomalyConfirm -> "异常波动"
        state is ScaleWeighingState.PendingCommit -> "等待写入"
        latestRecord != null -> "7日趋势"
        else -> "暂无记录"
    }

    val timeText: String
    val dateText: String
    when (state) {
        is ScaleWeighingState.PendingCommit,
        is ScaleWeighingState.AnomalyConfirm,
        is ScaleWeighingState.Syncing,
        is ScaleWeighingState.Success,
        is ScaleWeighingState.Error,
        -> {
            timeText = "刚刚"
            dateText = DateTimeFormatter.ofPattern("MM-dd").format(java.time.LocalDate.now(zone))
        }
        else -> {
            val measuredAt = latestRecord?.measurement?.measuredAt
            if (measuredAt != null) {
                val zoned = measuredAt.atZone(zone)
                timeText = timeFmt.format(zoned)
                dateText = dateFmt.format(zoned)
            } else {
                timeText = "--:--"
                dateText = "--"
            }
        }
    }

    val isImpedanceScanning = state is ScaleWeighingState.WeightLockedWaitImpedance
    val isWriting = state is ScaleWeighingState.Syncing
    val fatScanPhase = rememberScanPhase(isImpedanceScanning || isWriting)

    Column(modifier = modifier.fillMaxWidth().background(Stone)) {
        HorizontalDivider(thickness = 1.5.dp, color = Ink)

        // Main weight readout
        Box(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onWeightClick).padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.Bottom,
            ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = intPart,
                    color = Ink,
                    fontSize = 60.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.SansSerif,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    lineHeight = 60.sp,
                )
                Text(
                    text = decPart,
                    color = InkSoft,
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.SansSerif,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    lineHeight = 44.sp,
                    modifier = Modifier.padding(bottom = 5.dp),
                )
                Text(
                    text = "KG",
                    color = Graphite,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(start = 5.dp, bottom = 34.dp),
                )
            }
            }
        }

        // Vernier scale
        VernierScaleRuler(
            weightKg = if (hasWeight) displayWeight.toFloat() else 80f,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(48.dp)
                .border(1.dp, Hairline)
                .background(Paper),
        )
        Box(Modifier.height(14.dp))

        // 3-column Swiss metric grid
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .background(Stone),
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("体脂率", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Graphite)
                Text(
                    fatValue,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = Ink,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                if (isImpedanceScanning) {
                    Canvas(modifier = Modifier.fillMaxWidth().height(2.dp)) {
                        drawRect(Hairline, size = size)
                        val bar = size.width * 0.45f
                        val x = -bar + (size.width + bar) * fatScanPhase
                        drawRect(Signal, topLeft = Offset(x, 0f), size = Size(bar, size.height))
                    }
                } else {
                    Text(fatSubNote, fontFamily = FontFamily.Monospace, fontSize = 9.sp, color = Graphite)
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Hairline))
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("较上次", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Graphite)
                Text(
                    deltaText,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = Ink,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Text(deltaSub, fontFamily = FontFamily.Monospace, fontSize = 9.sp, color = Graphite)
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Hairline))
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("记录时间", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = Graphite)
                Text(
                    timeText,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = Ink,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Text(
                    dateText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    color = Graphite,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        // Telemetry bar
        TelemetryBar(
            state = state,
            latestRecord = latestRecord,
            healthConnectDestinationId = healthConnectDestinationId,
            onUndo = onUndo,
            onConfirmAnomaly = onConfirmAnomaly,
            onDiscardAnomaly = onDiscardAnomaly,
            onToggleTrend = onToggleTrend,
            onRetryWrite = onRetryWrite,
        )
    }
}

@Composable
private fun TelemetryBar(
    state: ScaleWeighingState,
    latestRecord: StoredScaleMeasurement?,
    healthConnectDestinationId: String,
    onUndo: () -> Unit,
    onConfirmAnomaly: () -> Unit,
    onDiscardAnomaly: () -> Unit,
    onToggleTrend: () -> Unit,
    onRetryWrite: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Paper)) {
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        when (state) {
            is ScaleWeighingState.PendingCommit -> {
                val total = (HomeDesignTokens.UNDO_SECONDS * 1000).toLong()
                val fraction = (state.remainingMs.toFloat() / total).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp)) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(2.dp)
                            .background(Signal)
                            .align(Alignment.TopStart),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = String.format(Locale.US, "%.1fs 后写入 Health Sync", state.remainingMs / 1000.0),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            color = Ink,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        MiniButton(text = "撤回", onClick = onUndo, highlighted = false)
                    }
                }
            }

            is ScaleWeighingState.AnomalyConfirm -> {
                Box(Modifier.fillMaxWidth().background(AmberHold).heightIn(min = 44.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "骤变 ${formatDelta(state.deltaKg)} · 确认写入？",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp,
                            color = Ink,
                            modifier = Modifier.weight(1f),
                        )
                        MiniButton(text = "丢弃", onClick = onDiscardAnomaly, highlighted = false)
                        MiniButton(text = "写入", onClick = onConfirmAnomaly, highlighted = true)
                    }
                }
            }

            is ScaleWeighingState.Syncing -> {
                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp)) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Text(
                            text = "→ HEALTH SYNC · 写入中…",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = InkSoft,
                        )
                    }
                }
            }

            is ScaleWeighingState.Error -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onRetryWrite)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "→ HEALTH SYNC · 写入失败 · 点击重试",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = Signal,
                    )
                    Text("重试 ↻", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Ink)
                }
            }

            is ScaleWeighingState.Success,
            is ScaleWeighingState.Idle,
            is ScaleWeighingState.WeighingLive,
            is ScaleWeighingState.WeightLockedWaitImpedance,
            -> {
                val latestSynced = latestRecord != null &&
                    healthConnectDestinationId in latestRecord.syncedDestinations
                val time = latestRecord?.measurement?.measuredAt?.atZone(ZoneId.systemDefault())
                    ?.format(DateTimeFormatter.ofPattern("HH:mm"))
                val text = when {
                    state is ScaleWeighingState.Success -> "已写入 Health Connect"
                    latestSynced && time != null -> "上次写入 · $time"
                    latestRecord != null -> "上次测量 · 待补同步"
                    else -> "暂无称重记录"
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = InkSoft,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "趋势 ›",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = Ink,
                        modifier = Modifier.clickable(onClick = onToggleTrend).padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniButton(text: String, onClick: () -> Unit, highlighted: Boolean) {
    Box(
        modifier = Modifier
            .background(if (highlighted) Signal else Stone)
            .border(1.dp, if (highlighted) Signal else Ink)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            color = if (highlighted) Paper else Ink,
        )
    }
}

@Composable
internal fun BluetoothGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.22f, size.height * 0.30f)
            lineTo(size.width * 0.78f, size.height * 0.66f)
            lineTo(size.width * 0.5f, size.height * 0.9f)
            lineTo(size.width * 0.5f, size.height * 0.1f)
            lineTo(size.width * 0.78f, size.height * 0.34f)
            lineTo(size.width * 0.22f, size.height * 0.70f)
        }
        drawPath(path, tint, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Square))
    }
}

@Composable
private fun VernierScaleRuler(weightKg: Float, modifier: Modifier = Modifier) {
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(
        color = Graphite,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
    )
    Canvas(modifier = modifier.clipToBounds()) {
        val pxPerKg = size.width / 8f
        val centerX = size.width / 2f
        val minKg = floor(weightKg - 5f).toInt()
        val maxKg = ceil(weightKg + 5f).toInt()
        for (kg10 in (minKg * 10)..(maxKg * 10)) {
            val kg = kg10 / 10f
            val x = centerX + (kg - weightKg) * pxPerKg
            if (x < -20f || x > size.width + 20f) continue
            val isMajor = kg10 % 10 == 0
            val isHalf = kg10 % 5 == 0 && !isMajor
            when {
                isMajor -> {
                    drawLine(Ink, Offset(x, 0f), Offset(x, 19f), strokeWidth = 1.4f)
                    val label = kg.toInt().toString()
                    val measured = textMeasurer.measure(label, labelStyle)
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(x - measured.size.width / 2f, 25f),
                    )
                }
                isHalf -> drawLine(InkSoft, Offset(x, 0f), Offset(x, 14f), strokeWidth = 1.1f)
                else -> drawLine(Hairline, Offset(x, 0f), Offset(x, 9f), strokeWidth = 1f)
            }
        }
        // Center pointer triangle + line
        val pointer = Path().apply {
            moveTo(centerX - 6f, 0f)
            lineTo(centerX + 6f, 0f)
            lineTo(centerX, 9f)
            close()
        }
        drawPath(pointer, Signal)
        drawLine(
            Signal.copy(alpha = 0.85f),
            Offset(centerX, 8f),
            Offset(centerX, size.height),
            strokeWidth = 1.5f,
        )
    }
}

@Composable
private fun rememberScanPhase(active: Boolean): Float {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "scanPhase")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(1150),
        ),
        label = "scanBar",
    )
    return if (active) phase else 0f
}

private fun formatDelta(deltaKg: Double): String {
    val sign = if (deltaKg >= 0.0) "+" else ""
    return "$sign${String.format(Locale.US, "%.2f", deltaKg)} kg"
}

package dev.garminhealthsync.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.garminhealthsync.R
import dev.garminhealthsync.data.healthconnect.HealthConnectActivityGateway
import dev.garminhealthsync.data.healthconnect.HealthConnectStepsGateway
import dev.garminhealthsync.data.healthconnect.HealthConnectWellnessGateway
import dev.garminhealthsync.data.local.ActivitySyncState
import dev.garminhealthsync.data.local.MAX_SYNC_DAYS
import dev.garminhealthsync.data.local.StepsSyncState
import dev.garminhealthsync.data.local.WellnessSyncState
import dev.garminhealthsync.domain.StepsSyncRunner
import dev.garminhealthsync.security.PersonalApiKeyStore
import dev.garminhealthsync.worker.StepsSyncScheduler
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SyncAction { EnterKey, Unavailable, PermissionRequired, Sync }

internal fun syncAction(hasKey: Boolean, available: Boolean, permissionGranted: Boolean): SyncAction = when {
    !hasKey -> SyncAction.EnterKey
    !available -> SyncAction.Unavailable
    !permissionGranted -> SyncAction.PermissionRequired
    else -> SyncAction.Sync
}

@Composable
fun SyncScreen(privacyOnly: Boolean = false) {
    if (privacyOnly) {
        Surface(modifier = Modifier.fillMaxSize(), color = FlexokiColors.Paper) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("隐私与健康数据", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Garmin 密钥加密保存在此设备上，只发送给 Garmin。应用读取 Garmin 最近 30 天内的运动记录（含卡路里、心率、速度、功率及 GPS 轨迹）以及睡眠、日常心率、血氧、体重和步数并写入 Health Connect，数据不会发送到其他服务器。")
                Text("您可以在 Health Connect 中撤销写入权限，也可以在 Garmin Connect 中撤销密钥。")
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyStore = remember { PersonalApiKeyStore(context) }
    val stepsState = remember { StepsSyncState(context) }
    val activityState = remember { ActivitySyncState(context) }
    val wellnessState = remember { WellnessSyncState(context) }
    val settings = remember { context.getSharedPreferences("settings", 0) }
    val today = remember { LocalDate.now(ZoneId.systemDefault()) }
    var dateRange by remember { mutableStateOf(activityState.readDateRange(today)) }
    var latestRecord by remember { mutableStateOf(activityState.readLatestRecord()) }
    var recordExpanded by remember { mutableStateOf(false) }

    var keyInput by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(false) }
    var keyLoaded by remember { mutableStateOf(false) }
    var showKeyDialog by remember { mutableStateOf(false) }
    var syncAfterKey by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }

    var showRangeDialog by remember { mutableStateOf(false) }
    var rangeStartInput by remember { mutableStateOf(dateRange.first.toString()) }
    var rangeEndInput by remember { mutableStateOf(dateRange.second.toString()) }
    var rangeError by remember { mutableStateOf<String?>(null) }

    var permissionGranted by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progressPhase by remember { mutableStateOf("正在同步数据") }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var dailyEnabled by remember { mutableStateOf(settings.getBoolean("daily_sync", false)) }
    var lastSuccess by remember { mutableStateOf(stepsState.lastSuccess()) }
    var message by remember { mutableStateOf<String?>(null) }
    var isErrorMessage by remember { mutableStateOf(false) }

    val requiredPermissions = remember {
        setOf(HealthConnectStepsGateway.WRITE_PERMISSION) +
            HealthConnectActivityGateway.REQUIRED_WRITE_PERMISSIONS +
            HealthConnectWellnessGateway.WRITE_PERMISSIONS
    }
    val requestPermissions = remember {
        setOf(HealthConnectStepsGateway.WRITE_PERMISSION) +
            HealthConnectActivityGateway.ALL_WRITE_PERMISSIONS +
            HealthConnectWellnessGateway.WRITE_PERMISSIONS
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        permissionGranted = granted.containsAll(requiredPermissions)
        if (!permissionGranted) {
            isErrorMessage = true
            message = "未授予步数或运动写入权限。"
        } else {
            isErrorMessage = false
            message = "健康数据权限已更新。"
        }
    }

    LaunchedEffect(Unit) {
        try {
            hasKey = withContext(Dispatchers.IO) { keyStore.read() != null }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            isErrorMessage = true
            message = "无法读取已保存的密钥，请重新输入。"
        } finally {
            keyLoaded = true
        }
    }

    DisposableEffect(context) {
        val lifecycle = (context as LifecycleOwner).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    try {
                        available = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
                        permissionGranted = available && HealthConnectClient.getOrCreate(context)
                            .permissionController.getGrantedPermissions().containsAll(requiredPermissions)
                        lastSuccess = stepsState.lastSuccess()
                        latestRecord = activityState.readLatestRecord()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        available = false
                        permissionGranted = false
                        isErrorMessage = true
                        message = "无法检查 Health Connect 状态。"
                    }
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun beginSync() {
        when (syncAction(hasKey, available, permissionGranted)) {
            SyncAction.EnterKey -> {
                syncAfterKey = true
                keyError = null
                showKeyDialog = true
            }
            SyncAction.Unavailable -> {
                isErrorMessage = true
                message = "Health Connect 不可用。"
            }
            SyncAction.PermissionRequired -> {
                isErrorMessage = true
                message = "请先授予健康数据写入权限。"
            }
            SyncAction.Sync -> scope.launch {
                busy = true
                isErrorMessage = false
                progressPhase = "正在准备同步…"
                progressFraction = 0.05f
                message = null
                try {
                    StepsSyncRunner(context).sync { update ->
                        progressPhase = update.phase
                        progressFraction = update.fraction
                    }
                    lastSuccess = stepsState.lastSuccess()
                    latestRecord = activityState.readLatestRecord()
                    message = "同步完成。"
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    isErrorMessage = true
                    message = syncErrorMessage(error)
                } finally {
                    busy = false
                }
            }
        }
    }

    if (showKeyDialog) {
        AlertDialog(
            containerColor = FlexokiColors.Paper,
            onDismissRequest = {
                if (!busy) {
                    showKeyDialog = false
                    keyInput = ""
                }
            },
            title = { Text("输入 Garmin API Key", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("密钥加密保存在本设备上。", color = FlexokiColors.Muted, fontSize = 13.sp)
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it; keyError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Personal API Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    keyError?.let { Text(it, color = FlexokiColors.Red, fontSize = 13.sp) }
                }
            },
            confirmButton = {
                TextButton(enabled = keyInput.isNotBlank() && !busy, onClick = {
                    val key = keyInput.trim()
                    scope.launch {
                        var saved = false
                        busy = true
                        try {
                            withContext(Dispatchers.IO) { keyStore.save(key) }
                            keyInput = ""
                            hasKey = true
                            showKeyDialog = false
                            isErrorMessage = false
                            message = "密钥已保存。"
                            saved = true
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            keyError = "无法保存密钥，请重试。"
                        } finally {
                            busy = false
                        }
                        if (saved && syncAfterKey) beginSync()
                    }
                }) { Text(if (syncAfterKey) "保存并同步" else "保存") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showKeyDialog = false; keyInput = "" }) { Text("取消") }
            },
        )
    }

    if (showRangeDialog) {
        AlertDialog(
            containerColor = FlexokiColors.Paper,
            onDismissRequest = { showRangeDialog = false },
            title = { Text("同步时间范围", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            rangeStartInput = today.minusDays(7).toString()
                            rangeEndInput = today.toString()
                            rangeError = null
                        }) { Text("7 天") }
                        TextButton(onClick = {
                            rangeStartInput = today.minusDays(14).toString()
                            rangeEndInput = today.toString()
                            rangeError = null
                        }) { Text("14 天") }
                        TextButton(onClick = {
                            rangeStartInput = today.minusDays(MAX_SYNC_DAYS).toString()
                            rangeEndInput = today.toString()
                            rangeError = null
                        }) { Text("30 天") }
                    }
                    Text("受三星健康同步策略限制，最多同步最近 30 天。", color = FlexokiColors.Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = rangeStartInput,
                        onValueChange = { rangeStartInput = it; rangeError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("开始日期 (YYYY-MM-DD)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = rangeEndInput,
                        onValueChange = { rangeEndInput = it; rangeError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("结束日期 (YYYY-MM-DD)") },
                        singleLine = true,
                    )
                    rangeError?.let { Text(it, color = FlexokiColors.Red, fontSize = 13.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsedStart = runCatching { LocalDate.parse(rangeStartInput.trim()) }.getOrNull()
                    val parsedEnd = runCatching { LocalDate.parse(rangeEndInput.trim()) }.getOrNull()
                    val earliest = today.minusDays(MAX_SYNC_DAYS)
                    when {
                        parsedStart == null || parsedEnd == null -> rangeError = "请输入有效的 YYYY-MM-DD 日期。"
                        parsedStart.isAfter(parsedEnd) -> rangeError = "开始日期不能晚于结束日期。"
                        parsedStart.isBefore(earliest) -> rangeError = "最早只能从 $earliest 开始（最多 30 天）。"
                        parsedEnd.isAfter(today) -> rangeError = "结束日期不能晚于今天（$today）。"
                        else -> {
                            activityState.saveDateRange(parsedStart, parsedEnd)
                            wellnessState.clearCursor()
                            dateRange = parsedStart to parsedEnd
                            showRangeDialog = false
                        }
                    }
                }) { Text("完成") }
            },
            dismissButton = {
                TextButton(onClick = { showRangeDialog = false }) { Text("取消") }
            },
        )
    }

    val lastSyncText = if (lastSuccess == 0L) {
        "上次同步：暂无"
    } else {
        "上次同步：${DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(lastSuccess))}"
    }

    Surface(modifier = Modifier.fillMaxSize(), color = FlexokiColors.Paper) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_logo),
                        contentDescription = "Garmin Health Sync",
                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)),
                    )
                    Text("Garmin Health Sync", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = FlexokiColors.Ink)
                }
                TextButton(enabled = !busy, onClick = {
                    syncAfterKey = false
                    keyError = null
                    showKeyDialog = true
                }) { Text(if (hasKey) "更换密钥" else "设置密钥", color = FlexokiColors.Cyan) }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("今日同步", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = FlexokiColors.Ink)
                Text("Garmin Connect → Health Connect", color = FlexokiColors.Muted, fontSize = 14.sp)
            }

            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FlexokiColors.CyanSoft).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier.size(8.dp).clip(CircleShape).background(if (isErrorMessage) FlexokiColors.Red else FlexokiColors.Cyan),
                        )
                        Text(
                            text = when {
                                busy -> "正在同步"
                                isErrorMessage -> "同步提示"
                                else -> "准备就绪"
                            },
                            color = if (isErrorMessage) FlexokiColors.Red else FlexokiColors.Cyan,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                    }
                    Button(
                        onClick = { beginSync() },
                        enabled = keyLoaded && !busy,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = FlexokiColors.Cyan, contentColor = Color.White),
                    ) {
                        Text(if (busy) "同步中…" else "↻ 立即同步", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (busy) "正在同步数据" else "健康数据，保持同步",
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = FlexokiColors.Ink,
                    )
                    Text(message ?: lastSyncText, color = if (isErrorMessage) FlexokiColors.Red else FlexokiColors.Muted, fontSize = 13.sp)
                }
                if (busy) {
                    LinearProgressIndicator(
                        progress = { progressFraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                        color = FlexokiColors.Cyan,
                        trackColor = FlexokiColors.UiLine,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(progressPhase, color = FlexokiColors.Muted, fontSize = 12.sp)
                        Text("${(progressFraction * 100).toInt()}%", color = FlexokiColors.Muted, fontSize = 12.sp)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("同步动态", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = FlexokiColors.Ink)
                val record = latestRecord
                if (record == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FlexokiColors.Bg2).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(FlexokiColors.Cyan))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("等待首次同步", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = FlexokiColors.Ink)
                            Text("点击上方「立即同步」接入运动与日常健康数据", fontSize = 12.sp, color = FlexokiColors.Muted)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(FlexokiColors.Bg2)
                            .animateContentSize()
                            .clickable { recordExpanded = !recordExpanded }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(FlexokiColors.Cyan),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(record.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = FlexokiColors.Ink)
                                    Text(record.summary, fontSize = 12.sp, color = FlexokiColors.Muted)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (recordExpanded) "收起 ▴" else "展开 ▾",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = FlexokiColors.Cyan,
                            )
                        }
                        if (recordExpanded && record.details.isNotEmpty()) {
                            HorizontalDivider(color = FlexokiColors.UiLine)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                record.details.forEach { line ->
                                    Text(line, fontSize = 12.sp, color = FlexokiColors.Muted)
                                }
                            }
                        }
                    }
                }
            }

            Column {
                Text("同步设置", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = FlexokiColors.Ink, modifier = Modifier.padding(bottom = 8.dp))
                SettingRow(
                    glyph = "◷",
                    glyphBg = FlexokiColors.BlueSoft,
                    glyphColor = FlexokiColors.Blue,
                    title = "同步时间范围",
                    subtitle = "${dateRange.first} 至 ${dateRange.second}",
                    action = {
                        TextButton(enabled = !busy, onClick = {
                            rangeStartInput = dateRange.first.toString()
                            rangeEndInput = dateRange.second.toString()
                            rangeError = null
                            showRangeDialog = true
                        }) { Text("修改", color = FlexokiColors.Cyan) }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)
                SettingRow(
                    glyph = "↻",
                    glyphBg = FlexokiColors.GreenSoft,
                    glyphColor = FlexokiColors.Green,
                    title = "每日自动同步",
                    subtitle = "每日 09:00 左右自动同步（低电量不运行）",
                    action = {
                        Switch(
                            checked = dailyEnabled,
                            enabled = !busy,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = FlexokiColors.Cyan,
                                uncheckedThumbColor = Color.White,
                                uncheckedTrackColor = FlexokiColors.UiBorder,
                            ),
                            onCheckedChange = { enabled ->
                                try {
                                    StepsSyncScheduler.setEnabled(context, enabled)
                                    settings.edit().putBoolean("daily_sync", enabled).apply()
                                    dailyEnabled = enabled
                                } catch (error: Exception) {
                                    isErrorMessage = true
                                    message = "无法更新自动同步设置。"
                                }
                            },
                        )
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)
                SettingRow(
                    glyph = "↗",
                    glyphBg = FlexokiColors.CyanSoft,
                    glyphColor = FlexokiColors.Cyan,
                    title = "Garmin Connect",
                    subtitle = if (hasKey) "密钥已保存" else "尚未设置密钥",
                    action = {
                        TextButton(enabled = !busy, onClick = {
                            syncAfterKey = false
                            keyError = null
                            showKeyDialog = true
                        }) { Text(if (hasKey) "更换" else "设置", color = FlexokiColors.Cyan) }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)
                SettingRow(
                    glyph = "✚",
                    glyphBg = FlexokiColors.BlueSoft,
                    glyphColor = FlexokiColors.Blue,
                    title = "Health Connect",
                    subtitle = when {
                        !available -> "当前不可用"
                        permissionGranted -> "已授权运动、睡眠与日常健康写入"
                        else -> "尚未授予全部写入权限"
                    },
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(enabled = available && !busy, onClick = {
                                runCatching {
                                    context.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
                                }.onFailure {
                                    isErrorMessage = true
                                    message = "无法打开 Health Connect 设置。"
                                }
                            }) { Text("查看数据", color = FlexokiColors.Blue) }
                            TextButton(enabled = available && !busy, onClick = {
                                permissionLauncher.launch(requestPermissions)
                            }) { Text("授权", color = FlexokiColors.Cyan) }
                        }
                    },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SettingRow(
    glyph: String,
    glyphBg: Color,
    glyphColor: Color,
    title: String,
    subtitle: String,
    action: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).background(glyphBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(glyph, color = glyphColor, fontSize = 18.sp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = FlexokiColors.Ink)
                Text(subtitle, fontSize = 12.sp, color = FlexokiColors.Muted)
            }
        }
        Spacer(Modifier.width(8.dp))
        action()
    }
}
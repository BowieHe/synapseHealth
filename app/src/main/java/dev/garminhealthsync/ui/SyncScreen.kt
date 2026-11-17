package dev.garminhealthsync.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.garminhealthsync.data.healthconnect.HealthConnectStepsGateway
import dev.garminhealthsync.data.local.StepsSyncState
import dev.garminhealthsync.domain.StepsSyncRunner
import dev.garminhealthsync.security.PersonalApiKeyStore
import dev.garminhealthsync.worker.StepsSyncScheduler
import java.time.Instant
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
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("隐私与健康数据", style = MaterialTheme.typography.headlineSmall)
            Text("Garmin 密钥加密保存在此设备上，只发送给 Garmin。应用读取 Garmin 步数并写入 Health Connect；数据不会发送到其他服务器。")
            Text("您可以在 Health Connect 中撤销写入权限，也可以在 Garmin Connect 中撤销密钥。")
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyStore = remember { PersonalApiKeyStore(context) }
    val stateStore = remember { StepsSyncState(context) }
    val settings = remember { context.getSharedPreferences("settings", 0) }
    var keyInput by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(false) }
    var keyLoaded by remember { mutableStateOf(false) }
    var showKeyDialog by remember { mutableStateOf(false) }
    var syncAfterKey by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }
    var permissionGranted by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var dailyEnabled by remember { mutableStateOf(settings.getBoolean("daily_sync", false)) }
    var lastSuccess by remember { mutableStateOf(stateStore.lastSuccess()) }
    var message by remember { mutableStateOf<String?>(null) }
    val permission = HealthConnectStepsGateway.WRITE_PERMISSION
    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        permissionGranted = permission in granted
        if (!permissionGranted) message = "未授予步数写入权限。"
    }

    LaunchedEffect(Unit) {
        try {
            hasKey = withContext(Dispatchers.IO) { keyStore.read() != null }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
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
                            .permissionController.getGrantedPermissions().contains(permission)
                        lastSuccess = stateStore.lastSuccess()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        available = false
                        permissionGranted = false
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
            SyncAction.Unavailable -> message = "Health Connect 不可用。"
            SyncAction.PermissionRequired -> message = "请先授予步数写入权限。"
            SyncAction.Sync -> scope.launch {
                busy = true
                message = "正在同步步数…"
                try {
                    StepsSyncRunner(context).sync()
                    lastSuccess = stateStore.lastSuccess()
                    message = "步数同步完成。"
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    message = syncErrorMessage(error)
                } finally {
                    busy = false
                }
            }
        }
    }

    if (showKeyDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    showKeyDialog = false
                    keyInput = ""
                }
            },
            title = { Text("Garmin Personal API Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it; keyError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("API Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    keyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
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

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Garmin Health Sync", style = MaterialTheme.typography.headlineSmall)
        Text(if (hasKey) "Garmin：密钥已保存" else "Garmin：尚未设置密钥")
        if (hasKey) {
            TextButton(enabled = !busy, onClick = {
                syncAfterKey = false
                keyError = null
                showKeyDialog = true
            }) { Text("更换密钥") }
        }
        HorizontalDivider()
        Text(when {
            !available -> "Health Connect：不可用"
            permissionGranted -> "Health Connect：已授权步数写入"
            else -> "Health Connect：尚未授权"
        })
        OutlinedButton(enabled = available && !busy, onClick = {
            permissionLauncher.launch(setOf(permission))
        }) { Text("管理健康数据授权") }
        Button(enabled = keyLoaded && !busy, onClick = { beginSync() }) { Text("立即同步") }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("每日自动同步")
            Switch(checked = dailyEnabled, enabled = !busy, onCheckedChange = { enabled ->
                try {
                    StepsSyncScheduler.setEnabled(context, enabled)
                    settings.edit().putBoolean("daily_sync", enabled).apply()
                    dailyEnabled = enabled
                } catch (error: Exception) {
                    message = "无法更新自动同步设置。"
                }
            })
        }
        Text(if (lastSuccess == 0L) "上次同步：暂无" else "上次同步：${DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(lastSuccess))}")
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}
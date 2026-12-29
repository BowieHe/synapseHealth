package dev.synapsehealth.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.synapsehealth.R
import dev.synapsehealth.data.healthconnect.HealthConnectBodyMeasurementDestination
import dev.synapsehealth.data.local.RememberedScaleDevice
import dev.synapsehealth.data.local.ScaleMeasurementLedger
import dev.synapsehealth.data.local.ScaleMeasurementStore
import dev.synapsehealth.data.local.ScaleProfileStore
import dev.synapsehealth.data.local.StoredScaleMeasurement
import dev.synapsehealth.domain.ScaleWeighInCoordinator
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleUserProfile
import dev.synapsehealth.scale.ble.RememberedTarget
import dev.synapsehealth.scale.ble.ScaleBleCallbacks
import dev.synapsehealth.scale.ble.ScaleBleController
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface WeighInUiState {
    data object Idle : WeighInUiState
    data object Scanning : WeighInUiState
    data class Connected(val deviceName: String) : WeighInUiState
    data class MeasuringWeight(val weightKg: Double) : WeighInUiState
    data class MeasuringImpedance(val weightKg: Double) : WeighInUiState
    data class Saved(val weightKg: Double, val bodyFatPercent: Double?, val synced: Boolean) : WeighInUiState
    data class Error(val text: String) : WeighInUiState
}

@Composable
fun ScaleWeighInContent(
    modifier: Modifier = Modifier,
    profileStore: ScaleProfileStore,
    ledger: ScaleMeasurementStore,
    reserveVersion: () -> Long,
    healthConnectAvailable: Boolean,
    onRequestHealthPermissions: () -> Unit,
    onOpenSettingsForBindKey: (driverId: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val dateTimeFmt = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm") }
    val bleController = remember { ScaleBleController(context) }

    var profile by remember { mutableStateOf(profileStore.readProfile()) }
    var remembered by remember { mutableStateOf(profileStore.readRememberedDevice()) }
    var records by remember { mutableStateOf<List<StoredScaleMeasurement>>(emptyList()) }
    LaunchedEffect(Unit) {
        records = withContext(Dispatchers.IO) { ledger.list() }
    }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var uiState by remember { mutableStateOf<WeighInUiState>(WeighInUiState.Idle) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var startAfterProfile by remember { mutableStateOf(false) }
    var exportNotice by remember { mutableStateOf<String?>(null) }

    val blePermissions = remember {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }

    fun hasBlePermissions(): Boolean = blePermissions.all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun launchBleWeighIn(activeProfile: ScaleUserProfile) {
        val target = remembered?.let { RememberedTarget(it.macAddress, it.name, it.driverId) }
        val config = profileStore.readDriverConfig()
        uiState = WeighInUiState.Scanning
        bleController.startWeighIn(
            profile = activeProfile,
            remembered = target,
            driverConfig = config,
            callbacks = object : ScaleBleCallbacks {
                override fun onScanning() {
                    uiState = WeighInUiState.Scanning
                }

                override fun onDeviceConnected(macAddress: String, deviceName: String, driverId: String) {
                    val saved = RememberedScaleDevice(macAddress, deviceName, driverId)
                    profileStore.saveRememberedDevice(saved)
                    remembered = saved
                    uiState = WeighInUiState.Connected(deviceName)
                }

                override fun onMeasuringWeight(liveWeightKg: Double) {
                    if (liveWeightKg > 0.0) uiState = WeighInUiState.MeasuringWeight(liveWeightKg)
                }

                override fun onMeasuringImpedance(lockedWeightKg: Double) {
                    uiState = WeighInUiState.MeasuringImpedance(lockedWeightKg)
                }

                override fun onConfigRequired(driverId: String, key: String) {
                    uiState = WeighInUiState.Error(context.getString(R.string.scale_error_bind_key_required))
                    onOpenSettingsForBindKey(driverId)
                }

                override fun onError(message: String) {
                    uiState = WeighInUiState.Error(message)
                }

                override fun onCompleted(
                    macAddress: String,
                    deviceName: String,
                    driverId: String,
                    reading: ScaleReading,
                ) {
                    val savedDevice = RememberedScaleDevice(macAddress, deviceName, driverId)
                    profileStore.saveRememberedDevice(savedDevice)
                    remembered = savedDevice

                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                val destination = if (healthConnectAvailable) {
                                    HealthConnectBodyMeasurementDestination(HealthConnectClient.getOrCreate(context))
                                } else {
                                    UnavailableDestination
                                }
                                val coordinator = ScaleWeighInCoordinator(ledger = ledger, destination = destination)
                                coordinator.recordAndSync(
                                    reading = reading,
                                    profile = activeProfile,
                                    driverId = driverId,
                                    deviceName = deviceName,
                                    version = reserveVersion(),
                                    zone = zone,
                                )
                            }
                            records = withContext(Dispatchers.IO) { ledger.list() }
                            uiState = WeighInUiState.Saved(
                                weightKg = result.stored.measurement.weightKg,
                                bodyFatPercent = result.stored.measurement.bodyFatPercent,
                                synced = result.synced,
                            )
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            uiState = WeighInUiState.Error(context.getString(R.string.scale_error_save_failed))
                        }
                    }
                }
            },
        )
    }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        if (results.values.all { it }) {
            val activeProfile = profile
            if (activeProfile != null) {
                launchBleWeighIn(activeProfile)
            } else {
                startAfterProfile = true
                showProfileDialog = true
            }
        } else {
            uiState = WeighInUiState.Error(context.getString(R.string.scale_error_ble_permission))
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(ledger.exportJson().toByteArray(Charsets.UTF_8))
                    }
                }
            }.onSuccess {
                exportNotice = context.getString(R.string.scale_msg_exported)
            }.onFailure {
                exportNotice = context.getString(R.string.scale_error_export_failed)
            }
        }
    }

    fun requestStartWeighIn() {
        exportNotice = null
        val activeProfile = profile
        if (activeProfile == null) {
            startAfterProfile = true
            showProfileDialog = true
            return
        }
        if (!hasBlePermissions()) {
            blePermissionLauncher.launch(blePermissions)
            return
        }
        launchBleWeighIn(activeProfile)
    }

    fun retryUnsyncedRecords() {
        if (!healthConnectAvailable) {
            uiState = WeighInUiState.Error(context.getString(R.string.msg_hc_unavailable))
            return
        }
        scope.launch {
            try {
                val retried = withContext(Dispatchers.IO) {
                    val destination = HealthConnectBodyMeasurementDestination(HealthConnectClient.getOrCreate(context))
                    if (!destination.hasWritePermissions()) return@withContext -1
                    ScaleWeighInCoordinator(ledger = ledger, destination = destination)
                        .retryUnsynced(reserveVersion())
                }
                if (retried < 0) {
                    onRequestHealthPermissions()
                } else {
                    records = withContext(Dispatchers.IO) { ledger.list() }
                    exportNotice = context.getString(R.string.scale_msg_retried, retried)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                uiState = WeighInUiState.Error(context.getString(R.string.scale_error_sync_failed))
            }
        }
    }

    DisposableEffect(context) {
        val lifecycle = (context as LifecycleOwner).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                bleController.stop()
                if (uiState is WeighInUiState.Scanning ||
                    uiState is WeighInUiState.Connected ||
                    uiState is WeighInUiState.MeasuringWeight ||
                    uiState is WeighInUiState.MeasuringImpedance
                ) {
                    uiState = WeighInUiState.Idle
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            bleController.stop()
        }
    }

    if (showProfileDialog) {
        ScaleProfileDialog(
            initial = profile,
            onDismiss = {
                showProfileDialog = false
                startAfterProfile = false
            },
            onSave = { saved ->
                profileStore.saveProfile(saved)
                profile = saved
                showProfileDialog = false
                if (startAfterProfile) {
                    startAfterProfile = false
                    requestStartWeighIn()
                }
            },
        )
    }

    val isActiveScan = uiState is WeighInUiState.Scanning ||
        uiState is WeighInUiState.Connected ||
        uiState is WeighInUiState.MeasuringWeight ||
        uiState is WeighInUiState.MeasuringImpedance
    val unsyncedCount = records.count { HealthConnectBodyMeasurementDestination.DESTINATION_ID !in it.syncedDestinations }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Live weigh-in card
        item(key = "live-weigh-in-card") {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = FlexokiColors.GreenSoft),
            ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val isErr = uiState is WeighInUiState.Error
                            Box(
                                modifier = Modifier.size(8.dp).clip(CircleShape)
                                    .background(if (isErr) FlexokiColors.Red else FlexokiColors.Green),
                            )
                            Text(
                                text = when (uiState) {
                                    WeighInUiState.Idle -> stringResource(R.string.scale_status_idle)
                                    WeighInUiState.Scanning -> stringResource(R.string.scale_status_scanning)
                                    is WeighInUiState.Connected -> stringResource(R.string.scale_status_connected)
                                    is WeighInUiState.MeasuringWeight -> stringResource(R.string.scale_status_weighing)
                                    is WeighInUiState.MeasuringImpedance -> stringResource(R.string.scale_status_body_fat)
                                    is WeighInUiState.Saved -> stringResource(R.string.scale_status_saved)
                                    is WeighInUiState.Error -> stringResource(R.string.status_notice)
                                },
                                color = if (isErr) FlexokiColors.Red else FlexokiColors.Green,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                            )
                        }
                        when (val s = uiState) {
                            WeighInUiState.Idle -> Text(
                                text = stringResource(R.string.scale_idle_hint),
                                color = FlexokiColors.Ink,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                            )

                            WeighInUiState.Scanning -> Text(
                                text = stringResource(R.string.scale_scanning_hint),
                                color = FlexokiColors.Ink,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                            )

                            is WeighInUiState.Connected -> Text(
                                text = stringResource(R.string.scale_connected_hint, s.deviceName),
                                color = FlexokiColors.Ink,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                            )

                            is WeighInUiState.MeasuringWeight -> Text(
                                text = String.format(Locale.US, "%.2f kg", s.weightKg),
                                color = FlexokiColors.Ink,
                                fontWeight = FontWeight.Bold,
                                fontSize = 30.sp,
                            )

                            is WeighInUiState.MeasuringImpedance -> {
                                Text(
                                    text = String.format(Locale.US, "%.2f kg", s.weightKg),
                                    color = FlexokiColors.Ink,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 30.sp,
                                )
                                Text(
                                    text = stringResource(R.string.scale_keep_standing_hint),
                                    color = FlexokiColors.Muted,
                                    fontSize = 13.sp,
                                )
                            }

                            is WeighInUiState.Saved -> {
                                val summary = buildString {
                                    append(String.format(Locale.US, "%.2f kg", s.weightKg))
                                    s.bodyFatPercent?.let { append(String.format(Locale.US, " · %.1f%%", it)) }
                                }
                                Text(summary, color = FlexokiColors.Ink, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                                Text(
                                    text = stringResource(
                                        if (s.synced) R.string.scale_saved_and_synced else R.string.scale_saved_local_only,
                                    ),
                                    color = if (s.synced) FlexokiColors.Cyan else FlexokiColors.Red,
                                    fontSize = 13.sp,
                                )
                            }

                            is WeighInUiState.Error -> Text(
                                text = s.text,
                                color = FlexokiColors.Red,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                            )
                        }
                    }

                    FilledIconButton(
                        onClick = {
                            if (isActiveScan) {
                                bleController.stop()
                                uiState = WeighInUiState.Idle
                            } else {
                                requestStartWeighIn()
                            }
                        },
                        modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (isActiveScan) FlexokiColors.Red else FlexokiColors.Green,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            imageVector = if (isActiveScan) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(
                                if (isActiveScan) R.string.cd_stop_weigh_in else R.string.cd_start_weigh_in,
                            ),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                exportNotice?.let { notice ->
                    Text(notice, color = FlexokiColors.Muted, fontSize = 12.sp)
                }
            }
            }
        }

        // Permanent scale history header + actions
        item(key = "scale-history-header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.scale_history_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = FlexokiColors.Ink,
                )
                Row {
                    if (unsyncedCount > 0) {
                        IconButton(onClick = { retryUnsyncedRecords() }) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.cd_retry_scale_sync),
                                tint = FlexokiColors.Red,
                            )
                        }
                    }
                    IconButton(onClick = { showProfileDialog = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.cd_edit_scale_profile),
                            tint = FlexokiColors.Cyan,
                        )
                    }
                    if (records.isNotEmpty()) {
                        IconButton(onClick = { exportLauncher.launch("synapsehealth-scale-history.json") }) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = stringResource(R.string.cd_export_scale_json),
                                tint = FlexokiColors.Blue,
                            )
                        }
                    }
                }
            }
        }

        if (records.isEmpty()) {
            item(key = "scale-history-empty") {
                Text(
                    text = stringResource(R.string.scale_history_empty),
                    color = FlexokiColors.Muted,
                    fontSize = 13.sp,
                )
            }
        } else {
            items(records, key = { it.measurement.id }) { item ->
                val m = item.measurement
                val isSynced = HealthConnectBodyMeasurementDestination.DESTINATION_ID in item.syncedDestinations
                val isExpanded = expandedId == m.id
                val timeStr = dateTimeFmt.format(m.measuredAt.atZone(zone))
                val headline = buildString {
                    append(String.format(Locale.US, "%.2f kg", m.weightKg))
                    m.bodyFatPercent?.let { append(String.format(Locale.US, " · %.1f%%", it)) }
                }
                Card(
                    modifier = Modifier.fillMaxWidth().animateContentSize(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = FlexokiColors.Bg2),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedId = if (isExpanded) null else m.id },
                    ) {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text(headline, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) },
                            supportingContent = { Text("$timeStr · ${m.deviceName}", fontSize = 12.sp) },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (isSynced) Icons.Rounded.CheckCircle else Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = if (isSynced) FlexokiColors.Cyan else FlexokiColors.Red,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Icon(
                                        imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = stringResource(if (isExpanded) R.string.cd_collapse else R.string.cd_expand),
                                        tint = FlexokiColors.Muted,
                                    )
                                }
                            },
                        )
                        if (isExpanded) {
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = FlexokiColors.UiLine)
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val detailLines = buildList {
                                    add("BMI: ${String.format(Locale.US, "%.1f", m.bmi)}")
                                    m.bmrKcalPerDay?.let { add("BMR: ${it.toInt()} kcal/d") }
                                    m.leanBodyMassKg?.let { add("LBM: ${String.format(Locale.US, "%.2f", it)} kg") }
                                    m.bodyWaterMassKg?.let { add("Water: ${String.format(Locale.US, "%.2f", it)} kg") }
                                    m.boneMassKg?.let { add("Bone: ${String.format(Locale.US, "%.2f", it)} kg") }
                                    m.visceralFatIndex?.let { add("Visceral Fat: ${it.toInt()}") }
                                    m.proteinPercent?.let { add("Protein: ${String.format(Locale.US, "%.1f", it)}%") }
                                    m.skeletalMusclePercent?.let { add("Skeletal Muscle: ${String.format(Locale.US, "%.1f", it)}%") }
                                    m.rawImpedanceOhm?.let { add("Impedance: ${it.toInt()} Ω") }
                                    m.heartRateBpm?.let { add("HR: $it bpm") }
                                }
                                detailLines.forEach { line ->
                                    Text(line, fontSize = 12.sp, color = FlexokiColors.Muted)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    IconButton(onClick = {
                                        val targetId = m.id
                                        scope.launch {
                                            records = withContext(Dispatchers.IO) {
                                                ledger.delete(targetId)
                                                ledger.list()
                                            }
                                            if (expandedId == targetId) expandedId = null
                                        }
                                    }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = stringResource(R.string.cd_delete_scale_record),
                                            tint = FlexokiColors.Red,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ScaleProfileDialog(
    initial: ScaleUserProfile?,
    onDismiss: () -> Unit,
    onSave: (ScaleUserProfile) -> Unit,
) {
    var heightText by remember { mutableStateOf(initial?.heightCm?.toString() ?: "") }
    var birthYearText by remember { mutableStateOf(initial?.birthYear?.toString() ?: "") }
    var sex by remember { mutableStateOf(initial?.sex ?: BiologicalSex.MALE) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    AlertDialog(
        containerColor = FlexokiColors.Paper,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_scale_profile_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.dialog_scale_profile_hint), color = FlexokiColors.Muted, fontSize = 12.sp)
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { heightText = it.filter(Char::isDigit).take(3); errorText = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.dialog_scale_height_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = birthYearText,
                    onValueChange = { birthYearText = it.filter(Char::isDigit).take(4); errorText = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.dialog_scale_birth_year_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { sex = BiologicalSex.MALE },
                    ) {
                        RadioButton(selected = sex == BiologicalSex.MALE, onClick = { sex = BiologicalSex.MALE })
                        Text(stringResource(R.string.sex_male), fontSize = 14.sp)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { sex = BiologicalSex.FEMALE },
                    ) {
                        RadioButton(selected = sex == BiologicalSex.FEMALE, onClick = { sex = BiologicalSex.FEMALE })
                        Text(stringResource(R.string.sex_female), fontSize = 14.sp)
                    }
                }
                errorText?.let { Text(it, color = FlexokiColors.Red, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val h = heightText.toIntOrNull()
                val y = birthYearText.toIntOrNull()
                if (h == null || h !in 90..240 || y == null || y !in 1900..2020) {
                    errorText = context.getString(R.string.dialog_scale_profile_error)
                } else {
                    onSave(ScaleUserProfile(heightCm = h, birthYear = y, sex = sex))
                }
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private object UnavailableDestination : dev.synapsehealth.domain.BodyMeasurementDestination {
    override val id: String = HealthConnectBodyMeasurementDestination.DESTINATION_ID
    override suspend fun write(measurements: List<dev.synapsehealth.domain.BodyMeasurement>, version: Long) {
        error("Health Connect is unavailable")
    }
}

fun defaultScaleLedgerFile(context: android.content.Context): File =
    File(context.applicationContext.filesDir, ScaleMeasurementLedger.FILE_NAME)

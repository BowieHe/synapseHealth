package dev.synapsehealth.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import dev.synapsehealth.data.healthconnect.HealthConnectBodyMeasurementDestination
import dev.synapsehealth.data.local.LatestSyncRecord
import dev.synapsehealth.data.local.RememberedScaleDevice
import dev.synapsehealth.data.local.ScaleMeasurementStore
import dev.synapsehealth.data.local.ScaleProfileStore
import dev.synapsehealth.data.local.StoredScaleMeasurement
import dev.synapsehealth.home.BleScaleEvent
import dev.synapsehealth.home.BleScanRequest
import dev.synapsehealth.home.HapticEvent
import dev.synapsehealth.home.HealthWriteResult
import dev.synapsehealth.home.HomeDesignTokens
import dev.synapsehealth.home.ScaleWeighingEvent
import dev.synapsehealth.home.ScaleWeighingFsm
import dev.synapsehealth.home.ScaleWeighingState
import dev.synapsehealth.home.ScanRateLimiter
import dev.synapsehealth.home.SyncPipelineStatus
import dev.synapsehealth.home.syncPipelineState
import dev.synapsehealth.home.platform.AndroidBleScaleScanner
import dev.synapsehealth.home.platform.AndroidHealthDataWriter
import dev.synapsehealth.home.platform.AndroidLifecycleForegroundObserver
import dev.synapsehealth.home.platform.ComposeHapticFeedbackDriver
import dev.synapsehealth.ui.mascot.VaultBoyMascot
import dev.synapsehealth.ui.mascot.VaultBoyState
import dev.synapsehealth.ui.mascot.syncMascotState
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleUserProfile
import dev.synapsehealth.scale.bia.BodyCompositionCalculator
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private data class PendingScaleCapture(
    val reading: ScaleReading,
    val profile: ScaleUserProfile,
    val driverId: String,
    val deviceName: String,
)

private val Paper = Color(HomeDesignTokens.PAPER)
private val Ink = Color(HomeDesignTokens.INK)
private val InkSoft = Color(HomeDesignTokens.INK_SOFT)
private val Graphite = Color(HomeDesignTokens.GRAPHITE)
private val Hairline = Color(HomeDesignTokens.HAIRLINE)
private val Signal = Color(HomeDesignTokens.SIGNAL)
private val Blue = Color(0xFF2B6CB0)
private val Stone = Color(HomeDesignTokens.STONE)

@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    headline: String,
    nextSyncSubtitle: String,
    latestRecord: LatestSyncRecord?,
    latestScaleRecord: StoredScaleMeasurement?,
    scaleProfileStore: ScaleProfileStore,
    scaleLedger: ScaleMeasurementStore,
    reserveVersion: () -> Long,
    busy: Boolean,
    hasError: Boolean,
    message: String?,
    progressPhase: String,
    progressFraction: Float,
    manualSyncCompleted: Boolean,
    healthConnectAvailable: Boolean,
    healthConnectPermissionGranted: Boolean,
    onSettingsClick: () -> Unit,
    onSync: () -> Unit,
    onOpenScaleHistory: () -> Unit,
    onOpenScaleDeviceSettings: () -> Unit,
    onScaleRecordsChanged: (StoredScaleMeasurement?) -> Unit,
    onRequestHealthPermissions: () -> Unit,
    onOpenBindKeySettings: (driverId: String) -> Unit,
) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val haptic = LocalHapticFeedback.current
    val hapticDriver = remember(haptic) { ComposeHapticFeedbackDriver(haptic) }
    val fsm = remember { ScaleWeighingFsm() }
    val rateLimiter = remember { ScanRateLimiter() }
    val scanner = remember { AndroidBleScaleScanner(context) }
    val healthWriter = remember(healthConnectAvailable) {
        AndroidHealthDataWriter(
            context = context,
            profileStore = scaleProfileStore,
            ledger = scaleLedger,
            healthConnectAvailable = { healthConnectAvailable },
        )
    }

    var records by remember { mutableStateOf<List<StoredScaleMeasurement>>(emptyList()) }
    LaunchedEffect(latestScaleRecord) {
        records = withContext(Dispatchers.IO) { scaleLedger.list() }
    }
    val activeProfile = remember { scaleProfileStore.readProfile() }

    var weighingState by remember { mutableStateOf<ScaleWeighingState>(ScaleWeighingState.Idle) }
    var pendingCapture by remember { mutableStateOf<PendingScaleCapture?>(null) }
    var retryMode by remember { mutableStateOf(false) }
    var scanNonce by remember { mutableIntStateOf(0) }
    var bleStatusText by remember { mutableStateOf("待机监听") }
    var bleStatusActive by remember { mutableStateOf(false) }
    var isForeground by remember {
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true)
    }

    val blePermissions = remember {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
    var blePermissionsGranted by remember {
        mutableStateOf(
            blePermissions.all { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            },
        )
    }
    val blePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        blePermissionsGranted = blePermissions.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (blePermissionsGranted) scanNonce++
    }
    LaunchedEffect(Unit) {
        if (!blePermissionsGranted) blePermissionLauncher.launch(blePermissions)
    }

    DisposableEffect(context) {
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        if (lifecycle == null) {
            onDispose { }
        } else {
            val observer = AndroidLifecycleForegroundObserver(lifecycle)
            val handle = observer.observe { resumed ->
                isForeground = resumed
                if (resumed) {
                    blePermissionsGranted = blePermissions.all { perm ->
                        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
                    }
                }
            }
            onDispose { handle.close() }
        }
    }

    fun lastCommittedWeight(): Double? = records.firstOrNull()?.measurement?.weightKg

    fun ensureBleReady(): Boolean {
        if (!blePermissionsGranted) {
            blePermissionLauncher.launch(blePermissions)
            return false
        }
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            runCatching {
                context.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            return false
        }
        return true
    }

    fun resumeAutoScan() {
        scanNonce++
    }

    fun ensurePendingCapture(weightKg: Double) {
        val existing = pendingCapture
        if (existing != null && existing.reading.weightKg == weightKg) return
        val profile = scaleProfileStore.readProfile() ?: return
        val remembered = scaleProfileStore.readRememberedDevice()
        pendingCapture = PendingScaleCapture(
            reading = ScaleReading(weightKg = weightKg),
            profile = profile,
            driverId = remembered?.driverId ?: "scale",
            deviceName = remembered?.name ?: "Bluetooth Scale",
        )
    }

    fun dispatch(event: ScaleWeighingEvent) {
        val prev = weighingState
        val isStepOffSignal = event is ScaleWeighingEvent.LiveWeight && event.weightKg <= 0.0
        val next = fsm.transition(prev, event, lastCommittedWeight())
        weighingState = next
        if (next is ScaleWeighingState.WeightLockedWaitImpedance && prev !is ScaleWeighingState.WeightLockedWaitImpedance) {
            hapticDriver.perform(HapticEvent.WeightLocked)
        }
        if (next is ScaleWeighingState.Success && prev !is ScaleWeighingState.Success) {
            hapticDriver.perform(HapticEvent.SyncSuccess)
        }
        when (next) {
            ScaleWeighingState.Idle -> {
                bleStatusText = "待机监听"
                bleStatusActive = false
                pendingCapture = null
                // On step-off the active BLE session is still listening for a re-weigh;
                // do not restart scanning (which would drop GATT and hit the 30s scan cooldown).
                if (prev !is ScaleWeighingState.Idle && !isStepOffSignal) resumeAutoScan()
            }
            is ScaleWeighingState.WeighingLive -> {
                bleStatusText = "实时称重"
                bleStatusActive = true
                pendingCapture = null
            }
            is ScaleWeighingState.WeightLockedWaitImpedance -> {
                bleStatusText = "测算阻抗"
                bleStatusActive = true
                pendingCapture = null
            }
            is ScaleWeighingState.PendingCommit -> {
                bleStatusText = "待机监听"
                bleStatusActive = false
                ensurePendingCapture(next.weightKg)
            }
            is ScaleWeighingState.AnomalyConfirm -> {
                bleStatusText = "异常挂起"
                bleStatusActive = true
            }
            is ScaleWeighingState.Syncing -> {
                bleStatusText = "写入中"
                bleStatusActive = true
                ensurePendingCapture(next.weightKg)
            }
            is ScaleWeighingState.Success -> {
                bleStatusText = "待机监听"
                bleStatusActive = false
            }
            is ScaleWeighingState.Error -> {
                bleStatusText = "写入失败"
                bleStatusActive = true
            }
        }
    }

    LaunchedEffect(isForeground, blePermissionsGranted, activeProfile, scanNonce) {
        if (!isForeground || activeProfile == null || !blePermissionsGranted) {
            scanner.stop()
            if (!isForeground) {
                bleStatusText = "已暂停"
                bleStatusActive = false
            }
            return@LaunchedEffect
        }
        val waitMs = rateLimiter.delayBeforeNextStart(SystemClock.elapsedRealtime())
        if (waitMs > 0L) delay(waitMs)
        if (!isForeground) return@LaunchedEffect
        rateLimiter.markStarted(SystemClock.elapsedRealtime())
        bleStatusText = "待机监听"
        bleStatusActive = false
        val config = scaleProfileStore.readDriverConfig()
        val remembered = scaleProfileStore.readRememberedDevice()
        scanner.start(
            BleScanRequest(
                profile = activeProfile,
                preferredDriverId = config.preferredDriverId,
                bindKeyHex = config.bindKeyHex,
                rememberedDeviceName = remembered?.name,
                rememberedDriverId = remembered?.driverId,
                rememberedMacAddress = remembered?.macAddress,
            ),
        ) { event ->
            when (event) {
                BleScaleEvent.Scanning -> {
                    if (weighingState is ScaleWeighingState.Idle) {
                        bleStatusText = "待机监听"
                        bleStatusActive = false
                    }
                }
                is BleScaleEvent.Connected -> {
                    val saved = RememberedScaleDevice(event.macAddress, event.deviceName, event.driverId)
                    scaleProfileStore.saveRememberedDevice(saved)
                    bleStatusText = "已连接"
                    bleStatusActive = true
                }
                is BleScaleEvent.LiveWeight -> dispatch(ScaleWeighingEvent.LiveWeight(event.weightKg))
                is BleScaleEvent.WeightLocked -> dispatch(ScaleWeighingEvent.WeightLocked(event.weightKg))
                is BleScaleEvent.ConfigRequired -> {
                    scanner.stop()
                    bleStatusText = "需要 Bind Key"
                    bleStatusActive = true
                    onOpenBindKeySettings(event.driverId)
                }
                is BleScaleEvent.Completed -> {
                    val profile = scaleProfileStore.readProfile()
                    val saved = RememberedScaleDevice(event.macAddress, event.deviceName, event.driverId)
                    scaleProfileStore.saveRememberedDevice(saved)
                    if (profile != null) {
                        val bodyFat = event.reading.impedanceOhm?.let { impedance ->
                            BodyCompositionCalculator.calculate(
                                weightKg = event.reading.weightKg,
                                impedanceOhm = impedance,
                                profile = profile,
                                ageYears = profile.ageYears(LocalDate.now(zone).year),
                            ).bodyFatPercent
                        }
                        pendingCapture = PendingScaleCapture(
                            reading = event.reading,
                            profile = profile,
                            driverId = event.driverId,
                            deviceName = event.deviceName,
                        )
                        dispatch(ScaleWeighingEvent.ImpedanceResult(event.reading.weightKg, bodyFat))
                    }
                }
                is BleScaleEvent.Error -> {
                    if (weighingState is ScaleWeighingState.Idle || weighingState is ScaleWeighingState.WeighingLive) {
                        if (event.message.contains("Bluetooth is off")) {
                            bleStatusText = "蓝牙未开启"
                            bleStatusActive = false
                        } else {
                            bleStatusText = "待机监听"
                            bleStatusActive = false
                            if (isForeground && event.message.contains("Scale not found")) {
                                scanNonce++
                            }
                        }
                    }
                }
            }
        }
        try {
            awaitCancellation()
        } finally {
            scanner.stop()
        }
    }

    DisposableEffect(Unit) {
        onDispose { scanner.stop() }
    }

    val countingDown = weighingState.isCountingDown
    LaunchedEffect(countingDown) {
        if (!countingDown) return@LaunchedEffect
        while (isActive) {
            delay(100L)
            if (weighingState.isCountingDown) {
                dispatch(ScaleWeighingEvent.Tick(100L))
            } else {
                break
            }
        }
    }

    val syncingState = weighingState as? ScaleWeighingState.Syncing
    LaunchedEffect(syncingState, retryMode) {
        if (syncingState == null) return@LaunchedEffect
        val result: HealthWriteResult
        if (retryMode) {
            val version = withContext(Dispatchers.IO) { reserveVersion() }
            val retried = healthWriter.retryUnsynced(version)
            result = if (retried >= 0) {
                HealthWriteResult(
                    synced = true,
                    bodyFatPercent = syncingState.bodyFatPercent,
                )
            } else {
                HealthWriteResult(
                    synced = false,
                    bodyFatPercent = syncingState.bodyFatPercent,
                    error = IllegalStateException("Health Connect retry failed"),
                )
            }
        } else {
            val capture = pendingCapture
            result = if (capture != null) {
                val version = withContext(Dispatchers.IO) { reserveVersion() }
                healthWriter.write(
                    reading = capture.reading,
                    profile = capture.profile,
                    driverId = capture.driverId,
                    deviceName = capture.deviceName,
                    version = version,
                    zone = zone,
                )
            } else {
                HealthWriteResult(
                    synced = false,
                    bodyFatPercent = syncingState.bodyFatPercent,
                    error = IllegalStateException("No scale reading captured"),
                )
            }
        }

        if (result.synced) {
            val updated = withContext(Dispatchers.IO) { scaleLedger.list() }
            records = updated
            onScaleRecordsChanged(updated.firstOrNull())
            val successState = fsm.markSyncSucceeded(syncingState)
            weighingState = if (result.bodyFatPercent != null) {
                successState.copy(bodyFatPercent = result.bodyFatPercent)
            } else {
                successState
            }
            hapticDriver.perform(HapticEvent.SyncSuccess)
            bleStatusText = "待机监听"
            bleStatusActive = false
            pendingCapture = null
            retryMode = false
        } else if (!healthConnectAvailable || !healthConnectPermissionGranted) {
            dispatch(ScaleWeighingEvent.SyncFailed(context.getString(dev.synapsehealth.R.string.msg_permissions_missing)))
        } else {
            dispatch(ScaleWeighingEvent.SyncFailed(context.getString(dev.synapsehealth.R.string.scale_error_sync_failed)))
        }
    }

    // Keep thumbs-up (Success) visible after scale sync succeeds, while restarting BLE
    // auto-listen in the background for the next weigh-in. Leaves Success only on a new
    // weigh-in / new sync, or when HomeScreen is destroyed.
    val isSyncSuccess = weighingState is ScaleWeighingState.Success
    LaunchedEffect(isSyncSuccess) {
        if (isSyncSuccess) resumeAutoScan()
    }
    LaunchedEffect(busy) {
        if (busy && weighingState is ScaleWeighingState.Success) {
            weighingState = ScaleWeighingState.Idle
            resumeAutoScan()
        }
    }

    var pullProgress by remember { mutableFloatStateOf(0f) }
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var thresholdHapticFired by remember { mutableStateOf(false) }
    val pullMaxPx = with(LocalDensity.current) { 180.dp.toPx() }
    val canPull = isForeground &&
        !busy &&
        weighingState !is ScaleWeighingState.Syncing &&
        weighingState !is ScaleWeighingState.WeightLockedWaitImpedance &&
        weighingState !is ScaleWeighingState.PendingCommit &&
        weighingState !is ScaleWeighingState.AnomalyConfirm &&
        weighingState !is ScaleWeighingState.WeighingLive

    val mascotState = when {
        busy || pullProgress > 0.02f -> VaultBoyState.SYNC
        hasError -> VaultBoyState.CONFUSED
        else -> when (weighingState) {
            is ScaleWeighingState.WeighingLive,
            is ScaleWeighingState.WeightLockedWaitImpedance,
            is ScaleWeighingState.PendingCommit -> VaultBoyState.LOOK_DOWN
            is ScaleWeighingState.AnomalyConfirm,
            is ScaleWeighingState.Error -> VaultBoyState.CONFUSED
            is ScaleWeighingState.Syncing -> VaultBoyState.SYNC
            is ScaleWeighingState.Success -> VaultBoyState.THUMBS_UP
            else -> syncMascotState(busy = false, hasError = false, manualSyncCompleted = manualSyncCompleted)
        }
    }

    var drawerOpen by remember { mutableStateOf(false) }
    val pipeline = syncPipelineState(
        foreground = isForeground,
        busy = busy,
        hasError = hasError,
        progress = progressFraction,
        phase = progressPhase,
    )
    val bluetoothTint = when {
        weighingState !is ScaleWeighingState.Idle && weighingState !is ScaleWeighingState.Success -> Signal
        bleStatusActive -> Blue
        else -> Graphite
    }
    val homeScrollState = rememberScrollState()
    val drawerVisibility = remember { MutableTransitionState(false) }
    drawerVisibility.targetState = drawerOpen
    val trend = remember { BringIntoViewRequester() }
    var revealTrend by remember { mutableStateOf(false) }
    LaunchedEffect(drawerOpen, drawerVisibility.isIdle, revealTrend) {
        if (!drawerOpen) revealTrend = false
        if (drawerOpen && drawerVisibility.isIdle && revealTrend) {
            trend.bringIntoView()
            revealTrend = false
        }
    }

    Column(
            modifier = modifier
                .fillMaxSize()
                .background(Paper)
                .verticalScroll(homeScrollState),
    ) {
        // 1. Minimal HUD
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Paper)
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        color = Ink,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    BluetoothGlyph(
                        tint = bluetoothTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                    IconButton(onClick = onSettingsClick, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "设置",
                        tint = Ink,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline.copy(alpha = 0.7f)))
            if (hasError && message != null) {
                Text(
                    text = message,
                    color = Signal,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
        }

        // 2. Layered Compose mascot stage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(248.dp)
                .clipToBounds()
                .pointerInput(canPull) {
                    if (!canPull) return@pointerInput
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragAccum = 0f
                            thresholdHapticFired = false
                        },
                        onVerticalDrag = { change, dragAmount ->
                            if (dragAmount > 0f || dragAccum > 0f) {
                                dragAccum = (dragAccum + dragAmount).coerceAtLeast(0f)
                                val updated = (dragAccum / pullMaxPx).coerceIn(0f, 1f)
                                pullProgress = updated
                                if (updated >= 0.88f && !thresholdHapticFired) {
                                    thresholdHapticFired = true
                                    hapticDriver.perform(HapticEvent.PullThreshold)
                                }
                                change.consume()
                            }
                        },
                        onDragEnd = {
                            val trigger = pullProgress >= 0.88f
                            pullProgress = 0f
                            dragAccum = 0f
                            thresholdHapticFired = false
                            if (trigger) onSync()
                        },
                        onDragCancel = {
                            pullProgress = 0f
                            dragAccum = 0f
                            thresholdHapticFired = false
                        },
                    )
                },
        ) {
            val scaleOperation = weighingState !is ScaleWeighingState.Idle && weighingState !is ScaleWeighingState.Success
            if (!scaleOperation && pipeline.status != SyncPipelineStatus.Active) {
                Text(
                    text = "点击手表或下拉同步",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = Graphite,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 20.dp, top = 8.dp),
                )
            }
            VaultBoyMascot(
                state = mascotState,
                onWatchClick = { if (isForeground && !busy) onSync() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .height(224.dp)
                    .graphicsLayer { translationY = pullProgress * 8.dp.toPx() },
            )
        }

        Spacer(Modifier.height(4.dp))
        OperationProgressRail(
            syncPipeline = pipeline,
            weighingState = weighingState,
        )

        // 3. Braun scale instrument
        BraunScaleDashboard(
            state = weighingState,
            latestRecord = records.firstOrNull(),
            previousRecord = records.drop(1).firstOrNull(),
            bleStatusText = "",
            bleStatusActive = false,
            isForeground = isForeground,
            healthConnectDestinationId = HealthConnectBodyMeasurementDestination.DESTINATION_ID,
            onWeightClick = {
                if (activeProfile == null) onOpenScaleDeviceSettings()
                else if (ensureBleReady()) {
                    drawerOpen = !drawerOpen
                }
            },
            onUndo = {
                pendingCapture = null
                dispatch(ScaleWeighingEvent.Undo)
            },
            onConfirmAnomaly = { dispatch(ScaleWeighingEvent.ConfirmAnomaly) },
            onDiscardAnomaly = {
                pendingCapture = null
                dispatch(ScaleWeighingEvent.DiscardAnomaly)
            },
            onToggleTrend = {
                revealTrend = !drawerOpen
                drawerOpen = !drawerOpen
            },
            onRetryWrite = {
                when {
                    !healthConnectAvailable || !healthConnectPermissionGranted -> onRequestHealthPermissions()
                    weighingState is ScaleWeighingState.Error -> {
                        retryMode = true
                        dispatch(ScaleWeighingEvent.RetrySync)
                    }
                    else -> drawerOpen = !drawerOpen
                }
            },
        )
        Box(Modifier.fillMaxWidth().height(1.5.dp).background(Ink))

        // 4. Latest sync log + inline Swiss grid drawer
        Column(Modifier.fillMaxWidth().background(Paper)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { drawerOpen = !drawerOpen }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = latestRecord?.title ?: "最近同步 · 尚未同步",
                        color = Ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Text(
                        text = latestRecord?.summary ?: "点击右侧图标同步最近 30 天数据",
                        color = Graphite,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Text(
                    text = if (drawerOpen) "⌃" else "⌄",
                    color = Ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))

            AnimatedVisibility(
                visibleState = drawerVisibility,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(Modifier.fillMaxWidth().bringIntoViewRequester(trend)) {
                    // 7-day weight trend
                    val recent = records.sortedBy { it.measurement.measuredAt }.takeLast(7)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "7-DAY WEIGHT TREND (KG)",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = Graphite,
                        )
                        if (recent.size >= 2) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.1f → %.1f",
                                    recent.first().measurement.weightKg,
                                    recent.last().measurement.weightKg,
                                ),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.sp,
                                color = Ink,
                            )
                        }
                    }
                    WeightTrendChart(
                        records = recent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .height(56.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))

                    latestRecord?.details?.takeIf { it.isNotEmpty() }?.let { details ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            details.forEach { line ->
                                Text(
                                    text = line,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = Graphite,
                                )
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DrawerButton(
                            text = "体脂秤历史 / 手动补录",
                            onClick = onOpenScaleHistory,
                            modifier = Modifier.weight(1f),
                        )
                        DrawerButton(
                            text = "蓝牙权限 / 重新扫描",
                            onClick = {
                                if (ensureBleReady()) {
                                    rateLimiter.reset()
                                    resumeAutoScan()
                                    drawerOpen = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                            outlineOnly = true,
                        )
                    }
                }
            }

        }
    }
}

@Composable
private fun OperationProgressRail(
    syncPipeline: dev.synapsehealth.home.SyncPipelineState,
    weighingState: ScaleWeighingState,
) {
    val weighing = weighingState !is ScaleWeighingState.Idle && weighingState !is ScaleWeighingState.Success
    if (!weighing && syncPipeline.status != SyncPipelineStatus.Active && syncPipeline.status != SyncPipelineStatus.Error) return
    val message = if (weighing) {
        when (weighingState) {
            is ScaleWeighingState.WeighingLive -> "正在测量体重 · 请保持站立"
            is ScaleWeighingState.WeightLockedWaitImpedance -> "正在测量体脂 · 请保持站立"
            is ScaleWeighingState.PendingCommit -> "正在整理称重结果"
            is ScaleWeighingState.AnomalyConfirm -> "请确认本次称重结果"
            is ScaleWeighingState.Syncing -> "正在写入健康记录"
            is ScaleWeighingState.Error -> "称重失败，请检查体脂秤"
            else -> "正在测量"
        }
    } else {
        when {
            syncPipeline.status == SyncPipelineStatus.Paused -> "后台休眠 · 同步已暂停"
            syncPipeline.status == SyncPipelineStatus.Error -> syncPipeline.phase.ifBlank { "同步中断，请检查连接" }
            syncPipeline.status == SyncPipelineStatus.Active -> syncPipeline.phase.ifBlank { "正在同步健康数据" }
            syncPipeline.progress >= 1f -> "同步完成"
            else -> "点击手表或下拉同步"
        }
    }
    val progress = if (weighing) {
        when (weighingState) {
            is ScaleWeighingState.WeighingLive -> .28f
            is ScaleWeighingState.WeightLockedWaitImpedance -> .62f
            is ScaleWeighingState.PendingCommit -> .78f
            is ScaleWeighingState.AnomalyConfirm -> .78f
            is ScaleWeighingState.Syncing -> .9f
            is ScaleWeighingState.Error -> .1f
            else -> 0f
        }
    } else syncPipeline.progress.coerceIn(0f, 1f)
    val status = if (weighing) {
        if (weighingState is ScaleWeighingState.Error) SyncPipelineStatus.Error else SyncPipelineStatus.Active
    } else syncPipeline.status
    val messageColor = when (status) {
        SyncPipelineStatus.Active, SyncPipelineStatus.Error -> Signal
        else -> Graphite
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = message,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = messageColor,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(Hairline),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(progress)
                    .height(3.dp)
                    .background(if (status == SyncPipelineStatus.Error) Signal else Ink),
            )
        }
    }
}

@Composable
private fun WeightTrendChart(
    records: List<StoredScaleMeasurement>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(2f, 3f), 0f)
        listOf(8f, size.height / 2f, size.height - 8f).forEach { y ->
            drawLine(Hairline, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f, pathEffect = dash)
        }
        if (records.isEmpty()) return@Canvas
        val weights = records.map { it.measurement.weightKg }
        val minW = (weights.minOrNull() ?: 0.0) - 0.6
        val maxW = (weights.maxOrNull() ?: 1.0) + 0.6
        val span = (maxW - minW).coerceAtLeast(0.1)
        val chartLeft = 8f
        val chartRight = size.width - 8f
        val chartTop = 8f
        val chartBottom = size.height - 8f
        val points = records.mapIndexed { index, item ->
            val x = if (records.size == 1) size.width / 2f else {
                chartLeft + (chartRight - chartLeft) * index / (records.size - 1)
            }
            val normalized = ((item.measurement.weightKg - minW) / span).toFloat()
            val y = chartBottom - normalized * (chartBottom - chartTop)
            Offset(x, y)
        }
        if (points.size >= 2) {
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, Ink, style = Stroke(width = 1.6f, cap = StrokeCap.Square, join = androidx.compose.ui.graphics.StrokeJoin.Miter))
            points.forEach { point ->
                drawCircle(Ink, radius = 2.2f, center = point)
            }
        }
        val last = points.last()
        drawCircle(Signal, radius = 3.4f, center = last)
    }
}

@Composable
private fun DrawerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlineOnly: Boolean = false,
) {
    Box(
        modifier = modifier
            .background(if (outlineOnly) Paper else Stone)
            .border(1.dp, if (outlineOnly) Hairline else Ink)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            color = if (outlineOnly) InkSoft else Ink,
        )
    }
}

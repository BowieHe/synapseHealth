package dev.synapsehealth.ui

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.res.stringResource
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
import dev.synapsehealth.R
import dev.synapsehealth.data.healthconnect.HealthConnectActivityGateway
import dev.synapsehealth.data.healthconnect.HealthConnectBodyMeasurementDestination
import dev.synapsehealth.data.healthconnect.HealthConnectStepsGateway
import dev.synapsehealth.data.healthconnect.HealthConnectWellnessGateway
import dev.synapsehealth.data.local.ActivitySyncState
import dev.synapsehealth.data.local.AppLanguage
import dev.synapsehealth.data.local.AppLanguageStore
import dev.synapsehealth.data.local.MAX_SYNC_DAYS
import dev.synapsehealth.data.local.ScaleMeasurementLedger
import dev.synapsehealth.data.local.ScaleProfileStore
import dev.synapsehealth.data.local.StepsSyncState
import dev.synapsehealth.data.local.WellnessSyncState
import dev.synapsehealth.domain.StepsSyncRunner
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.drivers.MiScaleS400Driver
import dev.synapsehealth.security.PersonalApiKeyStore
import java.util.Locale
import dev.synapsehealth.worker.MAX_DAILY_SYNC_TIMES
import dev.synapsehealth.worker.StepsSyncScheduler
import dev.synapsehealth.worker.nextScheduledDateTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ScreenRoute { Home, Settings, Scale }

internal enum class SyncAction { EnterKey, Unavailable, PermissionRequired, Sync }

internal fun syncAction(hasKey: Boolean, available: Boolean, permissionGranted: Boolean): SyncAction = when {
    !hasKey -> SyncAction.EnterKey
    !available -> SyncAction.Unavailable
    !permissionGranted -> SyncAction.PermissionRequired
    else -> SyncAction.Sync
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SyncScreen(privacyOnly: Boolean = false) {
    if (privacyOnly) {
        Scaffold(
            containerColor = FlexokiColors.Paper,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.privacy_title), fontWeight = FontWeight.Bold) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = FlexokiColors.Paper,
                        titleContentColor = FlexokiColors.Ink,
                    ),
                )
            },
        ) { innerPadding ->
            Column(
                Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.privacy_body_1))
                Text(stringResource(R.string.privacy_body_2))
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
    val scaleProfileStore = remember { ScaleProfileStore(context) }
    val scaleLedger = remember { ScaleMeasurementLedger(defaultScaleLedgerFile(context)) }
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone) }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val shortDateTimeFormatter = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm") }

    var route by remember { mutableStateOf(ScreenRoute.Home) }
    var scaleProfile by remember { mutableStateOf(scaleProfileStore.readProfile()) }
    var rememberedScale by remember { mutableStateOf(scaleProfileStore.readRememberedDevice()) }
    var s400BindKey by remember { mutableStateOf(scaleProfileStore.readDriverConfig().bindKeyHex) }
    var latestScaleRecord by remember { mutableStateOf(scaleLedger.list().firstOrNull()) }
    var showScaleProfileDialog by remember { mutableStateOf(false) }
    var showS400KeyDialog by remember { mutableStateOf(false) }
    var s400KeyInput by remember { mutableStateOf("") }
    var s400KeyError by remember { mutableStateOf<String?>(null) }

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
    var showLanguageDialog by remember { mutableStateOf(false) }
    var currentLanguage by remember { mutableStateOf(AppLanguageStore.read(context)) }
    var rangeStartInput by remember { mutableStateOf(dateRange.first.toString()) }
    var rangeEndInput by remember { mutableStateOf(dateRange.second.toString()) }
    var rangeError by remember { mutableStateOf<String?>(null) }

    var permissionGranted by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progressPhase by remember { mutableStateOf("") }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var dailyEnabled by remember { mutableStateOf(StepsSyncScheduler.isEnabled(context)) }
    var syncTimes by remember { mutableStateOf(StepsSyncScheduler.readSyncTimes(context)) }
    var lastSuccess by remember { mutableStateOf(stepsState.lastSuccess()) }
    var message by remember { mutableStateOf<String?>(null) }
    var isErrorMessage by remember { mutableStateOf(false) }

    BackHandler(enabled = route != ScreenRoute.Home) {
        route = ScreenRoute.Home
        scaleProfile = scaleProfileStore.readProfile()
        rememberedScale = scaleProfileStore.readRememberedDevice()
        latestScaleRecord = scaleLedger.list().firstOrNull()
    }

    val requiredPermissions = remember {
        setOf(HealthConnectStepsGateway.WRITE_PERMISSION) +
            HealthConnectActivityGateway.REQUIRED_WRITE_PERMISSIONS +
            HealthConnectWellnessGateway.WRITE_PERMISSIONS +
            HealthConnectBodyMeasurementDestination.WRITE_PERMISSIONS
    }
    val requestPermissions = remember {
        setOf(HealthConnectStepsGateway.WRITE_PERMISSION) +
            HealthConnectActivityGateway.ALL_WRITE_PERMISSIONS +
            HealthConnectWellnessGateway.WRITE_PERMISSIONS +
            HealthConnectBodyMeasurementDestination.WRITE_PERMISSIONS
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        permissionGranted = granted.containsAll(requiredPermissions)
        if (!permissionGranted) {
            isErrorMessage = true
            message = context.getString(R.string.msg_permissions_missing)
        } else {
            isErrorMessage = false
            message = context.getString(R.string.msg_permissions_updated)
        }
    }

    LaunchedEffect(Unit) {
        try {
            hasKey = withContext(Dispatchers.IO) { keyStore.read() != null }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            isErrorMessage = true
            message = context.getString(R.string.msg_key_read_failed)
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
                        latestScaleRecord = scaleLedger.list().firstOrNull()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        available = false
                        permissionGranted = false
                        isErrorMessage = true
                        message = context.getString(R.string.msg_hc_check_failed)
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
                message = context.getString(R.string.msg_hc_unavailable)
            }
            SyncAction.PermissionRequired -> {
                isErrorMessage = true
                message = context.getString(R.string.msg_permissions_missing)
                permissionLauncher.launch(requestPermissions)
            }
            SyncAction.Sync -> scope.launch {
                busy = true
                isErrorMessage = false
                progressPhase = context.getString(R.string.progress_prepare)
                progressFraction = 0.05f
                message = null
                try {
                    StepsSyncRunner(context).sync { update ->
                        progressPhase = update.phase
                        progressFraction = update.fraction
                    }
                    lastSuccess = stepsState.lastSuccess()
                    latestRecord = activityState.readLatestRecord()
                    message = context.getString(R.string.msg_sync_complete)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    isErrorMessage = true
                    message = context.getString(syncErrorMessageRes(error))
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
            title = { Text(stringResource(R.string.dialog_key_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.dialog_key_hint), color = FlexokiColors.Muted, fontSize = 13.sp)
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it; keyError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dialog_key_label)) },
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
                            message = context.getString(R.string.msg_key_saved)
                            saved = true
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            keyError = context.getString(R.string.dialog_key_save_error)
                        } finally {
                            busy = false
                        }
                        if (saved && syncAfterKey) beginSync()
                    }
                }) {
                    Text(
                        stringResource(if (syncAfterKey) R.string.action_save_and_sync else R.string.action_save),
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showKeyDialog = false; keyInput = "" }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showRangeDialog) {
        AlertDialog(
            containerColor = FlexokiColors.Paper,
            onDismissRequest = { showRangeDialog = false },
            title = { Text(stringResource(R.string.dialog_range_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            rangeStartInput = today.minusDays(7).toString()
                            rangeEndInput = today.toString()
                            rangeError = null
                        }) { Text(stringResource(R.string.preset_7d)) }
                        TextButton(onClick = {
                            rangeStartInput = today.minusDays(14).toString()
                            rangeEndInput = today.toString()
                            rangeError = null
                        }) { Text(stringResource(R.string.preset_14d)) }
                        TextButton(onClick = {
                            rangeStartInput = today.minusDays(MAX_SYNC_DAYS).toString()
                            rangeEndInput = today.toString()
                            rangeError = null
                        }) { Text(stringResource(R.string.preset_30d)) }
                    }
                    Text(stringResource(R.string.dialog_range_note), color = FlexokiColors.Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = rangeStartInput,
                        onValueChange = { rangeStartInput = it; rangeError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dialog_range_start)) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = rangeEndInput,
                        onValueChange = { rangeEndInput = it; rangeError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dialog_range_end)) },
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
                        parsedStart == null || parsedEnd == null ->
                            rangeError = context.getString(R.string.dialog_range_err_invalid)
                        parsedStart.isAfter(parsedEnd) ->
                            rangeError = context.getString(R.string.dialog_range_err_order)
                        parsedStart.isBefore(earliest) ->
                            rangeError = context.getString(R.string.dialog_range_err_min, earliest.toString())
                        parsedEnd.isAfter(today) ->
                            rangeError = context.getString(R.string.dialog_range_err_max, today.toString())
                        else -> {
                            activityState.saveDateRange(parsedStart, parsedEnd)
                            wellnessState.clearCursor()
                            dateRange = parsedStart to parsedEnd
                            showRangeDialog = false
                        }
                    }
                }) { Text(stringResource(R.string.action_done)) }
            },
            dismissButton = {
                TextButton(onClick = { showRangeDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showLanguageDialog) {
        AlertDialog(
            containerColor = FlexokiColors.Paper,
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(stringResource(R.string.dialog_language_title), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    AppLanguage.entries.forEach { lang ->
                        val label = lang.nativeLabel ?: stringResource(R.string.language_system)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showLanguageDialog = false
                                    if (lang != currentLanguage) {
                                        AppLanguageStore.save(context, lang)
                                        currentLanguage = lang
                                        (context as? Activity)?.recreate()
                                    }
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(
                                selected = lang == currentLanguage,
                                onClick = {
                                    showLanguageDialog = false
                                    if (lang != currentLanguage) {
                                        AppLanguageStore.save(context, lang)
                                        currentLanguage = lang
                                        (context as? Activity)?.recreate()
                                    }
                                },
                            )
                            Text(label, fontSize = 15.sp, color = FlexokiColors.Ink)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showScaleProfileDialog) {
        ScaleProfileDialog(
            initial = scaleProfile,
            onDismiss = { showScaleProfileDialog = false },
            onSave = { saved ->
                scaleProfileStore.saveProfile(saved)
                scaleProfile = saved
                showScaleProfileDialog = false
            },
        )
    }

    if (showS400KeyDialog) {
        AlertDialog(
            containerColor = FlexokiColors.Paper,
            onDismissRequest = { showS400KeyDialog = false },
            title = { Text(stringResource(R.string.dialog_s400_key_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.dialog_s400_key_hint), color = FlexokiColors.Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = s400KeyInput,
                        onValueChange = { raw ->
                            s400KeyInput = raw.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.lowercase().take(32)
                            s400KeyError = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dialog_s400_key_label)) },
                        singleLine = true,
                    )
                    s400KeyError?.let { Text(it, color = FlexokiColors.Red, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = s400KeyInput.trim()
                    if (trimmed.isNotEmpty() && !MiScaleS400Driver.isValidBindKey(trimmed)) {
                        s400KeyError = context.getString(R.string.dialog_s400_key_error)
                    } else {
                        scaleProfileStore.saveS400BindKey(trimmed.takeIf { it.isNotEmpty() })
                        s400BindKey = trimmed.takeIf { it.isNotEmpty() }
                        showS400KeyDialog = false
                    }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showS400KeyDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    val nowZoned = ZonedDateTime.now(zone)
    val homeHeadline = when {
        !hasKey && keyLoaded -> stringResource(R.string.home_headline_connect)
        hasKey && available && !permissionGranted -> stringResource(R.string.home_headline_permissions)
        lastSuccess == 0L -> stringResource(R.string.home_headline_not_synced)
        else -> {
            val lastZoned = Instant.ofEpochMilli(lastSuccess).atZone(zone)
            if (lastZoned.toLocalDate() == nowZoned.toLocalDate()) {
                stringResource(R.string.home_headline_synced_today, timeFormatter.format(lastZoned))
            } else {
                stringResource(R.string.home_headline_needs_sync, shortDateTimeFormatter.format(lastZoned))
            }
        }
    }

    val nextSyncSubtitle = if (dailyEnabled) {
        val nextAt = nextScheduledDateTime(nowZoned, syncTimes)
        val timeStr = timeFormatter.format(nextAt)
        if (nextAt.toLocalDate() == nowZoned.toLocalDate()) {
            stringResource(R.string.home_next_sync_today, timeStr)
        } else {
            stringResource(R.string.home_next_sync_tomorrow, timeStr)
        }
    } else {
        stringResource(R.string.home_auto_sync_off)
    }

    val listItemColors = ListItemDefaults.colors(
        containerColor = FlexokiColors.Paper,
        headlineColor = FlexokiColors.Ink,
        supportingColor = FlexokiColors.Muted,
    )

    Scaffold(
        containerColor = FlexokiColors.Paper,
        topBar = {
            when (route) {
                ScreenRoute.Settings, ScreenRoute.Scale -> TopAppBar(
                    title = {
                        Text(
                            stringResource(if (route == ScreenRoute.Settings) R.string.settings_title else R.string.scale_title),
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            route = ScreenRoute.Home
                            scaleProfile = scaleProfileStore.readProfile()
                            rememberedScale = scaleProfileStore.readRememberedDevice()
                            latestScaleRecord = scaleLedger.list().firstOrNull()
                        }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = FlexokiColors.Ink,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = FlexokiColors.Paper,
                        titleContentColor = FlexokiColors.Ink,
                    ),
                )

                ScreenRoute.Home -> TopAppBar(
                    title = {},
                    actions = {
                        IconButton(onClick = { route = ScreenRoute.Settings }) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(R.string.cd_settings),
                                tint = FlexokiColors.Ink,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = FlexokiColors.Paper,
                        titleContentColor = FlexokiColors.Ink,
                    ),
                )
            }
        },
    ) { innerPadding ->
        when (route) {
            ScreenRoute.Scale -> ScaleWeighInContent(
                modifier = Modifier.padding(innerPadding),
                profileStore = scaleProfileStore,
                ledger = scaleLedger,
                healthConnectAvailable = available,
                onRequestHealthPermissions = { permissionLauncher.launch(requestPermissions) },
                onOpenSettingsForBindKey = {
                    s400KeyInput = s400BindKey.orEmpty()
                    s400KeyError = null
                    route = ScreenRoute.Settings
                    showS400KeyDialog = true
                },
            )

            ScreenRoute.Settings -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
            ) {
                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_range_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Text(stringResource(R.string.setting_range_subtitle, dateRange.first.toString(), dateRange.second.toString()))
                    },
                    trailingContent = {
                        IconButton(enabled = !busy, onClick = {
                            rangeStartInput = dateRange.first.toString()
                            rangeEndInput = dateRange.second.toString()
                            rangeError = null
                            showRangeDialog = true
                        }) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.cd_edit_range),
                                tint = FlexokiColors.Cyan,
                            )
                        }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_auto_sync_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text(stringResource(R.string.setting_auto_sync_subtitle)) },
                    trailingContent = {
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
                                    dailyEnabled = enabled
                                } catch (error: Exception) {
                                    isErrorMessage = true
                                    message = context.getString(R.string.msg_auto_sync_failed)
                                }
                            },
                        )
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_sync_times_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.setting_sync_times_subtitle))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                syncTimes.forEach { slot ->
                                    val canRemove = syncTimes.size > 1
                                    InputChip(
                                        selected = true,
                                        enabled = !busy,
                                        onClick = {
                                            TimePickerDialog(
                                                context,
                                                { _, hourOfDay, minute ->
                                                    val updated = LocalTime.of(hourOfDay, minute)
                                                    syncTimes = StepsSyncScheduler.saveSyncTimes(
                                                        context,
                                                        syncTimes.map { if (it == slot) updated else it },
                                                    )
                                                },
                                                slot.hour,
                                                slot.minute,
                                                true,
                                            ).show()
                                        },
                                        label = { Text(timeFormatter.format(slot), fontSize = 13.sp) },
                                        trailingIcon = if (canRemove) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = stringResource(R.string.cd_remove_time),
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clickable(enabled = !busy) {
                                                            syncTimes = StepsSyncScheduler.saveSyncTimes(context, syncTimes - slot)
                                                        },
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                    },
                    trailingContent = {
                        IconButton(
                            enabled = !busy && syncTimes.size < MAX_DAILY_SYNC_TIMES,
                            onClick = {
                                val defaultHour = if (syncTimes.any { it.hour == 10 }) 21 else 10
                                TimePickerDialog(
                                    context,
                                    { _, hourOfDay, minute ->
                                        val added = LocalTime.of(hourOfDay, minute)
                                        syncTimes = StepsSyncScheduler.saveSyncTimes(context, syncTimes + added)
                                    },
                                    defaultHour,
                                    0,
                                    true,
                                ).show()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.cd_add_time),
                                tint = FlexokiColors.Cyan,
                            )
                        }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    modifier = Modifier.clickable(enabled = !busy) { showLanguageDialog = true },
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_language_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Text(currentLanguage.nativeLabel ?: stringResource(R.string.language_system))
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.setting_language_title),
                            tint = FlexokiColors.Muted,
                        )
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_garmin_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Text(stringResource(if (hasKey) R.string.setting_garmin_saved else R.string.setting_garmin_missing))
                    },
                    trailingContent = {
                        IconButton(enabled = !busy, onClick = {
                            syncAfterKey = false
                            keyError = null
                            showKeyDialog = true
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_swap_sync),
                                contentDescription = stringResource(R.string.cd_swap_key),
                                tint = FlexokiColors.Cyan,
                            )
                        }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_hc_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Text(
                            stringResource(
                                when {
                                    !available -> R.string.setting_hc_unavailable
                                    permissionGranted -> R.string.setting_hc_granted
                                    else -> R.string.setting_hc_missing
                                },
                            ),
                        )
                    },
                    trailingContent = {
                        Row {
                            IconButton(enabled = available && !busy, onClick = {
                                runCatching {
                                    context.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
                                }.onFailure {
                                    isErrorMessage = true
                                    message = context.getString(R.string.msg_hc_open_failed)
                                }
                            }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                                    contentDescription = stringResource(R.string.cd_open_health_connect),
                                    tint = FlexokiColors.Blue,
                                )
                            }
                            IconButton(enabled = available && !busy, onClick = {
                                permissionLauncher.launch(requestPermissions)
                            }) {
                                Icon(
                                    imageVector = if (permissionGranted) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
                                    contentDescription = stringResource(R.string.cd_grant_permissions),
                                    tint = if (permissionGranted) FlexokiColors.Cyan else FlexokiColors.Red,
                                )
                            }
                        }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_scale_profile_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        val p = scaleProfile
                        if (p != null) {
                            val sexLabel = stringResource(if (p.sex == BiologicalSex.MALE) R.string.sex_male else R.string.sex_female)
                            Text(stringResource(R.string.setting_scale_profile_value, p.heightCm, p.birthYear, sexLabel))
                        } else {
                            Text(stringResource(R.string.setting_scale_profile_missing))
                        }
                    },
                    trailingContent = {
                        IconButton(onClick = { showScaleProfileDialog = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.cd_edit_scale_profile),
                                tint = FlexokiColors.Cyan,
                            )
                        }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_scale_device_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        val d = rememberedScale
                        Text(if (d != null) "${d.name} (${d.macAddress})" else stringResource(R.string.setting_scale_device_none))
                    },
                    trailingContent = {
                        if (rememberedScale != null) {
                            IconButton(onClick = {
                                scaleProfileStore.clearRememberedDevice()
                                rememberedScale = null
                            }) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.cd_forget_scale),
                                    tint = FlexokiColors.Red,
                                )
                            }
                        }
                    },
                )
                HorizontalDivider(color = FlexokiColors.UiLine)

                ListItem(
                    colors = listItemColors,
                    headlineContent = { Text(stringResource(R.string.setting_s400_key_title), fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Text(
                            stringResource(
                                if (s400BindKey != null) R.string.setting_s400_key_saved else R.string.setting_s400_key_empty,
                            ),
                        )
                    },
                    trailingContent = {
                        IconButton(onClick = {
                            s400KeyInput = s400BindKey.orEmpty()
                            s400KeyError = null
                            showS400KeyDialog = true
                        }) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.setting_s400_key_title),
                                tint = FlexokiColors.Cyan,
                            )
                        }
                    },
                )
            }
            }

            ScreenRoute.Home -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(homeHeadline, fontSize = 23.sp, fontWeight = FontWeight.Bold, color = FlexokiColors.Ink)
                    Text(nextSyncSubtitle, color = FlexokiColors.Muted, fontSize = 13.5.sp)
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = FlexokiColors.CyanSoft),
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
                                    Box(
                                        modifier = Modifier.size(8.dp).clip(CircleShape).background(if (isErrorMessage) FlexokiColors.Red else FlexokiColors.Cyan),
                                    )
                                    Text(
                                        text = stringResource(
                                            when {
                                                busy -> R.string.status_syncing
                                                isErrorMessage -> R.string.status_notice
                                                else -> R.string.status_ready
                                            },
                                        ),
                                        color = if (isErrorMessage) FlexokiColors.Red else FlexokiColors.Cyan,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                    )
                                }
                                Text(
                                    text = when {
                                        busy -> stringResource(R.string.card_syncing_title)
                                        message != null -> message!!
                                        latestRecord != null -> latestRecord!!.summary
                                        else -> stringResource(R.string.card_idle_hint)
                                    },
                                    color = if (isErrorMessage) FlexokiColors.Red else FlexokiColors.Ink,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 15.sp,
                                )
                            }
                            FilledIconButton(
                                onClick = { beginSync() },
                                enabled = keyLoaded && !busy,
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = FlexokiColors.Cyan,
                                    contentColor = Color.White,
                                ),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(R.string.cd_sync_now),
                                    modifier = Modifier.size(24.dp),
                                )
                            }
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
                }

                // Body Scale card
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { route = ScreenRoute.Scale },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = FlexokiColors.GreenSoft),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(FlexokiColors.Green))
                                Text(
                                    text = stringResource(R.string.scale_card_title),
                                    color = FlexokiColors.Green,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                )
                            }
                            val scaleSummary = latestScaleRecord?.measurement?.let { m ->
                                val timeStr = shortDateTimeFormatter.format(m.measuredAt.atZone(zone))
                                buildString {
                                    append(String.format(Locale.US, "%.2f kg", m.weightKg))
                                    m.bodyFatPercent?.let { append(String.format(Locale.US, " · %.1f%%", it)) }
                                    append(" · $timeStr")
                                }
                            } ?: stringResource(R.string.scale_card_empty_hint)
                            Text(
                                text = scaleSummary,
                                color = FlexokiColors.Ink,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                            )
                        }
                        FilledIconButton(
                            onClick = { route = ScreenRoute.Scale },
                            modifier = Modifier.size(48.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = FlexokiColors.Green,
                                contentColor = Color.White,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_open_scale),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }

                latestRecord?.let { record ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.section_latest_sync), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = FlexokiColors.Ink)
                        Card(
                            modifier = Modifier.fillMaxWidth().animateContentSize(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = FlexokiColors.Bg2),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { recordExpanded = !recordExpanded },
                            ) {
                                ListItem(
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    headlineContent = { Text(record.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) },
                                    supportingContent = { Text(stringResource(R.string.latest_sync_tap_hint), fontSize = 12.sp) },
                                    trailingContent = {
                                        Icon(
                                            imageVector = if (recordExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = stringResource(if (recordExpanded) R.string.cd_collapse else R.string.cd_expand),
                                            tint = FlexokiColors.Cyan,
                                        )
                                    },
                                )
                                if (recordExpanded && record.details.isNotEmpty()) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = FlexokiColors.UiLine,
                                    )
                                    Column(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        record.details.forEach { line ->
                                            Text(line, fontSize = 12.sp, color = FlexokiColors.Muted)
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
    }
}

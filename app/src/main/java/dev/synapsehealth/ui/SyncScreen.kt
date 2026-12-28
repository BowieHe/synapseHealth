package dev.synapsehealth.ui

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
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
import dev.synapsehealth.data.local.AppLanguage
import dev.synapsehealth.data.local.AppLanguageStore
import dev.synapsehealth.data.local.LatestSyncRecord
import dev.synapsehealth.data.local.ScaleProfileStore
import dev.synapsehealth.data.local.SqliteScaleMeasurementStore
import dev.synapsehealth.data.local.SqliteSyncStateStore
import dev.synapsehealth.data.local.SyncRunFormatter
import dev.synapsehealth.data.local.SyncRunRecord
import dev.synapsehealth.data.local.SyncTrigger
import dev.synapsehealth.data.local.SynapseBackupManager
import dev.synapsehealth.data.local.SynapseHealthDatabase
import dev.synapsehealth.domain.StepsSyncRunner
import dev.synapsehealth.scale.drivers.MiScaleS400Driver
import dev.synapsehealth.security.PersonalApiKeyStore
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

private enum class ScreenRoute { Home, Settings, Scale, ScaleDevice }

internal enum class SyncAction { EnterKey, Unavailable, PermissionRequired, Sync }

internal fun syncAction(hasKey: Boolean, available: Boolean, permissionGranted: Boolean): SyncAction = when {
    !hasKey -> SyncAction.EnterKey
    !available -> SyncAction.Unavailable
    !permissionGranted -> SyncAction.PermissionRequired
    else -> SyncAction.Sync
}

@OptIn(ExperimentalMaterial3Api::class)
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
    val db = remember { SynapseHealthDatabase.getInstance(context) }
    val syncStateStore = remember { SqliteSyncStateStore(db, context) }
    val scaleProfileStore = remember { ScaleProfileStore(context) }
    val scaleLedger = remember { SqliteScaleMeasurementStore(db, defaultScaleLedgerFile(context)) }
    val backupManager = remember { SynapseBackupManager.fromContext(context) }
    val zone = remember { ZoneId.systemDefault() }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val shortDateTimeFormatter = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm") }

    var route by remember { mutableStateOf(ScreenRoute.Home) }
    var scaleProfile by remember { mutableStateOf(scaleProfileStore.readProfile()) }
    var rememberedScale by remember { mutableStateOf(scaleProfileStore.readRememberedDevice()) }
    var selectedScaleModel by remember { mutableStateOf(scaleProfileStore.readSelectedDriverId()) }
    var s400BindKey by remember { mutableStateOf(scaleProfileStore.readDriverConfig().bindKeyHex) }
    var latestScaleRecord by remember { mutableStateOf<dev.synapsehealth.data.local.StoredScaleMeasurement?>(null) }
    var showScaleProfileDialog by remember { mutableStateOf(false) }
    var showS400KeyDialog by remember { mutableStateOf(false) }
    var s400KeyInput by remember { mutableStateOf("") }
    var s400KeyError by remember { mutableStateOf<String?>(null) }

    var backfillDays by remember { mutableStateOf(7) }
    var latestRun by remember { mutableStateOf<SyncRunRecord?>(null) }
    var backupStatusMessage by remember { mutableStateOf<String?>(null) }
    var backupStatusIsError by remember { mutableStateOf(false) }

    var keyInput by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(false) }
    var keyLoaded by remember { mutableStateOf(false) }
    var showKeyDialog by remember { mutableStateOf(false) }
    var syncAfterKey by remember { mutableStateOf(false) }
    var keyError by remember { mutableStateOf<String?>(null) }

    var showLanguageDialog by remember { mutableStateOf(false) }
    var currentLanguage by remember { mutableStateOf(AppLanguageStore.read(context)) }

    var permissionGranted by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf(false) }
    var showPermissionPrompt by remember { mutableStateOf(false) }
    var manualSyncCompleted by remember { mutableStateOf(false) }
    LaunchedEffect(manualSyncCompleted) {
        if (manualSyncCompleted) {
            kotlinx.coroutines.delay(1800L)
            manualSyncCompleted = false
        }
    }
    var busy by remember { mutableStateOf(false) }
    var progressPhase by remember { mutableStateOf("") }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var dailyEnabled by remember { mutableStateOf(StepsSyncScheduler.isEnabled(context)) }
    var syncTimes by remember { mutableStateOf(StepsSyncScheduler.readSyncTimes(context)) }
    var lastSuccess by remember { mutableStateOf(0L) }
    var message by remember { mutableStateOf<String?>(null) }
    var isErrorMessage by remember { mutableStateOf(false) }

    suspend fun reloadLocalState() {
        val snapshot = withContext(Dispatchers.IO) {
            Triple(
                syncStateStore.readLastSuccess(),
                syncStateStore.readLatestSyncRun(),
                scaleLedger.list().firstOrNull(),
            ) to syncStateStore.readBackfillDays()
        }
        lastSuccess = snapshot.first.first
        latestRun = snapshot.first.second
        latestScaleRecord = snapshot.first.third
        backfillDays = snapshot.second
    }

    LaunchedEffect(Unit) {
        reloadLocalState()
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    val json = backupManager.exportBackupJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open destination file")
                }
                backupStatusIsError = false
                backupStatusMessage = context.getString(R.string.msg_backup_exported)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                backupStatusIsError = true
                backupStatusMessage = context.getString(R.string.msg_backup_export_failed)
            } finally {
                busy = false
            }
        }
    }

    val backupRestoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val summary = withContext(Dispatchers.IO) {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("Unable to read backup file")
                    backupManager.restoreBackupJson(raw)
                }
                scaleProfile = scaleProfileStore.readProfile()
                rememberedScale = scaleProfileStore.readRememberedDevice()
                selectedScaleModel = scaleProfileStore.readSelectedDriverId()
                reloadLocalState()
                backupStatusIsError = false
                backupStatusMessage = context.getString(
                    R.string.msg_backup_restored,
                    summary.scaleMeasurements,
                    summary.garminSummaries,
                )
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                backupStatusIsError = true
                backupStatusMessage = context.getString(R.string.msg_backup_restore_failed)
            } finally {
                busy = false
            }
        }
    }

    BackHandler(enabled = route != ScreenRoute.Home) {
        route = if (route == ScreenRoute.ScaleDevice) ScreenRoute.Settings else ScreenRoute.Home
        scaleProfile = scaleProfileStore.readProfile()
        rememberedScale = scaleProfileStore.readRememberedDevice()
        selectedScaleModel = scaleProfileStore.readSelectedDriverId()
        scope.launch { reloadLocalState() }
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

    suspend fun refreshHealthConnectStatus(): Boolean = try {
        available = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
        permissionGranted = available && HealthConnectClient.getOrCreate(context)
            .permissionController.getGrantedPermissions().containsAll(requiredPermissions)
        true
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        available = false
        permissionGranted = false
        isErrorMessage = true
        message = context.getString(R.string.msg_hc_check_failed)
        false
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

    LaunchedEffect(Unit) {
        if (refreshHealthConnectStatus() && available && !permissionGranted) {
            showPermissionPrompt = true
        }
    }

    DisposableEffect(context) {
        val lifecycle = (context as LifecycleOwner).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    if (refreshHealthConnectStatus()) {
                        reloadLocalState()
                    }
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun beginSync(
        trigger: SyncTrigger = SyncTrigger.MANUAL,
        requestBackfillDays: Int? = null,
    ) {
        manualSyncCompleted = false
        progressFraction = 0f
        progressPhase = ""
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
                    val run = StepsSyncRunner(context).sync(
                        trigger = trigger,
                        backfillDays = requestBackfillDays,
                    ) { update ->
                        progressPhase = update.phase
                        progressFraction = update.fraction
                    }
                    lastSuccess = run.finishedAtEpochMs
                    latestRun = run
                    latestScaleRecord = withContext(Dispatchers.IO) { scaleLedger.list().firstOrNull() }
                    message = context.getString(R.string.msg_sync_complete)
                    manualSyncCompleted = true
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

    if (showPermissionPrompt) {
        AlertDialog(
            containerColor = FlexokiColors.Paper,
            onDismissRequest = { showPermissionPrompt = false },
            title = { Text(stringResource(R.string.dialog_permissions_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(stringResource(R.string.dialog_permissions_body), color = FlexokiColors.Muted, fontSize = 14.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    showPermissionPrompt = false
                    permissionLauncher.launch(requestPermissions)
                }) {
                    Text(stringResource(R.string.action_authorize))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionPrompt = false }) {
                    Text(stringResource(R.string.action_not_now))
                }
            },
        )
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

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color(dev.synapsehealth.home.HomeDesignTokens.PAPER),
        topBar = {
            when (route) {
                ScreenRoute.Settings, ScreenRoute.Scale, ScreenRoute.ScaleDevice -> TopAppBar(
                    title = {
                        Text(
                            stringResource(
                                when (route) {
                                    ScreenRoute.Settings -> R.string.settings_title
                                    ScreenRoute.Scale -> R.string.scale_title
                                    else -> R.string.setting_scale_page_title
                                },
                            ),
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            route = if (route == ScreenRoute.ScaleDevice) ScreenRoute.Settings else ScreenRoute.Home
                            scaleProfile = scaleProfileStore.readProfile()
                            rememberedScale = scaleProfileStore.readRememberedDevice()
                            selectedScaleModel = scaleProfileStore.readSelectedDriverId()
                            scope.launch { reloadLocalState() }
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
                        containerColor = androidx.compose.ui.graphics.Color(dev.synapsehealth.home.HomeDesignTokens.PAPER),
                        titleContentColor = FlexokiColors.Ink,
                    ),
                )

                ScreenRoute.Home -> Unit
            }
        },
    ) { innerPadding ->
        when (route) {
            ScreenRoute.Scale -> ScaleWeighInContent(
                modifier = Modifier.padding(innerPadding),
                profileStore = scaleProfileStore,
                ledger = scaleLedger,
                reserveVersion = syncStateStore::reserveVersion,
                healthConnectAvailable = available,
                onRequestHealthPermissions = { permissionLauncher.launch(requestPermissions) },
                onOpenSettingsForBindKey = { driverId ->
                    scaleProfileStore.saveSelectedDriverId(driverId)
                    selectedScaleModel = driverId
                    s400KeyInput = s400BindKey.orEmpty()
                    s400KeyError = null
                    route = ScreenRoute.ScaleDevice
                    showS400KeyDialog = true
                },
            )

            ScreenRoute.ScaleDevice -> ScaleDeviceSettingsContent(
                modifier = Modifier.padding(innerPadding),
                profile = scaleProfile,
                onEditProfile = { showScaleProfileDialog = true },
                remembered = rememberedScale,
                onForgetDevice = {
                    scaleProfileStore.clearRememberedDevice()
                    rememberedScale = null
                },
                selectedDriverId = selectedScaleModel,
                onSelectDriverId = { driverId ->
                    scaleProfileStore.saveSelectedDriverId(driverId)
                    selectedScaleModel = driverId
                },
                s400BindKey = s400BindKey,
                onEditS400Key = {
                    s400KeyInput = s400BindKey.orEmpty()
                    s400KeyError = null
                    showS400KeyDialog = true
                },
            )

            ScreenRoute.Settings -> {
                val systemLocale = context.resources.configuration.locales[0]
                val systemLanguageLabel = when {
                    systemLocale.language.equals("zh", ignoreCase = true) -> {
                        val country = systemLocale.country
                        if (country.equals("TW", ignoreCase = true) ||
                            country.equals("HK", ignoreCase = true) ||
                            country.equals("MO", ignoreCase = true)
                        ) {
                            "繁體中文"
                        } else {
                            "简体中文"
                        }
                    }
                    systemLocale.language.equals("ja", ignoreCase = true) -> "日本語"
                    else -> "English"
                }
                val languageLabel = currentLanguage.nativeLabel
                    ?: stringResource(R.string.language_system_with_current, systemLanguageLabel)
                SettingsContent(
                    modifier = Modifier.padding(innerPadding),
                    backfillDays = backfillDays,
                    busy = busy,
                    onBackfillSync = {
                        route = ScreenRoute.Home
                        beginSync(trigger = SyncTrigger.BACKFILL, requestBackfillDays = backfillDays)
                    },
                    onSelectBackfillDays = { days ->
                        backfillDays = days
                        scope.launch(Dispatchers.IO) {
                            syncStateStore.saveBackfillDays(days)
                        }
                    },
                    dailyEnabled = dailyEnabled,
                    onDailyEnabledChange = { enabled ->
                        try {
                            StepsSyncScheduler.setEnabled(context, enabled)
                            dailyEnabled = enabled
                        } catch (error: Exception) {
                            isErrorMessage = true
                            message = context.getString(R.string.msg_auto_sync_failed)
                        }
                    },
                    syncTimes = syncTimes,
                    onEditSyncTime = { slot ->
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
                    onRemoveSyncTime = { slot ->
                        syncTimes = StepsSyncScheduler.saveSyncTimes(context, syncTimes - slot)
                    },
                    onAddSyncTime = {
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
                    canAddSyncTime = syncTimes.size < MAX_DAILY_SYNC_TIMES,
                    hasGarminKey = hasKey,
                    onConfigureGarmin = {
                        syncAfterKey = false
                        keyError = null
                        showKeyDialog = true
                    },
                    healthConnectAvailable = available,
                    healthConnectGranted = permissionGranted,
                    onHealthConnectClick = {
                        if (!permissionGranted) {
                            permissionLauncher.launch(requestPermissions)
                        } else {
                            runCatching {
                                context.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
                            }.onFailure {
                                isErrorMessage = true
                                message = context.getString(R.string.msg_hc_open_failed)
                            }
                        }
                    },
                    rememberedScaleName = rememberedScale?.let { it.name.ifBlank { it.driverId } },
                    onOpenScaleDevice = {
                        selectedScaleModel = scaleProfileStore.readSelectedDriverId()
                        rememberedScale = scaleProfileStore.readRememberedDevice()
                        route = ScreenRoute.ScaleDevice
                    },
                    onExportBackup = {
                        backupStatusMessage = null
                        val fileName = "synapsehealth-backup-${LocalDate.now(zone)}.json"
                        backupExportLauncher.launch(fileName)
                    },
                    onRestoreBackup = {
                        backupStatusMessage = null
                        backupRestoreLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                    backupStatusMessage = backupStatusMessage,
                    backupStatusIsError = backupStatusIsError,
                    languageLabel = languageLabel,
                    onLanguageClick = { showLanguageDialog = true },
                )
            }

            ScreenRoute.Home -> HomeScreen(
                modifier = Modifier.padding(innerPadding),
                headline = homeHeadline,
                nextSyncSubtitle = nextSyncSubtitle,
                latestRecord = latestRun?.let { formatLatestSyncRecord(context, it, zone) },
                latestScaleRecord = latestScaleRecord,
                scaleProfileStore = scaleProfileStore,
                scaleLedger = scaleLedger,
                reserveVersion = syncStateStore::reserveVersion,
                busy = busy,
                hasError = isErrorMessage,
                message = message,
                progressPhase = progressPhase,
                progressFraction = progressFraction,
                manualSyncCompleted = manualSyncCompleted,
                healthConnectAvailable = available,
                healthConnectPermissionGranted = permissionGranted,
                onSettingsClick = {
                    backupStatusMessage = null
                    route = ScreenRoute.Settings
                },
                onSync = { beginSync(trigger = SyncTrigger.MANUAL) },
                onOpenScaleHistory = { route = ScreenRoute.Scale },
                onOpenScaleDeviceSettings = {
                    selectedScaleModel = scaleProfileStore.readSelectedDriverId()
                    rememberedScale = scaleProfileStore.readRememberedDevice()
                    route = ScreenRoute.ScaleDevice
                },
                onScaleRecordsChanged = { latestScaleRecord = it },
                onRequestHealthPermissions = { permissionLauncher.launch(requestPermissions) },
                onOpenBindKeySettings = { driverId ->
                    scaleProfileStore.saveSelectedDriverId(driverId)
                    selectedScaleModel = driverId
                    s400KeyInput = s400BindKey.orEmpty()
                    s400KeyError = null
                    route = ScreenRoute.ScaleDevice
                    showS400KeyDialog = true
                },
            )
        }
    }
}

private fun formatLatestSyncRecord(
    context: Context,
    run: SyncRunRecord,
    zone: ZoneId,
): LatestSyncRecord {
    val modeLabel = context.getString(
        if (run.triggerType == SyncTrigger.BACKFILL) R.string.sync_mode_backfill else R.string.sync_mode_incremental,
    )
    val skippedNote = if (run.skippedTypes.isEmpty()) {
        ""
    } else {
        context.getString(R.string.record_detail_skipped, run.skippedTypes.joinToString())
    }
    val details = buildList {
        add(
            context.getString(
                R.string.record_detail_range,
                run.actualStartDate.toString(),
                run.actualEndDate.toString(),
                SyncRunFormatter.formatTime(run.finishedAtEpochMs, zone),
                modeLabel,
            ),
        )
        add(context.getString(R.string.record_detail_steps, run.stepsDays))
        add(
            context.getString(
                R.string.record_detail_activities,
                run.activitiesFetched,
                run.activitiesWritten,
                skippedNote,
            ),
        )
        add(
            context.getString(
                R.string.record_detail_wellness,
                run.sleepSessions,
                run.heartRateDays,
                run.spo2Readings,
                run.weightEntries,
            ),
        )
        add(
            context.getString(
                R.string.record_detail_wellness_extra,
                run.restingHrDays,
                run.vo2MaxEntries,
                run.hrvDays,
                run.hydrationDays,
            ),
        )
        if (run.scaleRetried > 0) {
            add(context.getString(R.string.record_detail_scale_retried, run.scaleRetried))
        }
    }
    return LatestSyncRecord(
        title = SyncRunFormatter.formatTimestampTitle(
            prefix = context.getString(R.string.section_latest_sync),
            finishedAtEpochMs = run.finishedAtEpochMs,
            zone = zone,
        ),
        summary = context.getString(
            R.string.record_summary,
            run.activitiesWritten,
            run.sleepSessions,
            run.heartRateDays,
        ),
        details = details,
    )
}

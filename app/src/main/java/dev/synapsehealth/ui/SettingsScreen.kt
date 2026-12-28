package dev.synapsehealth.ui

import androidx.compose.foundation.background
import dev.synapsehealth.home.HomeDesignTokens
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.synapsehealth.R
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private enum class ServiceStatus { Connected, NeedsAttention, Unavailable, NotSet }

private fun serviceStatusColor(status: ServiceStatus): Color = when (status) {
    ServiceStatus.Connected -> Color(HomeDesignTokens.INK)
    ServiceStatus.NeedsAttention -> Color(HomeDesignTokens.SIGNAL)
    ServiceStatus.Unavailable, ServiceStatus.NotSet -> Color(HomeDesignTokens.GRAPHITE)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsContent(
    modifier: Modifier = Modifier,
    backfillDays: Int,
    busy: Boolean,
    onBackfillSync: () -> Unit,
    onSelectBackfillDays: (Int) -> Unit,
    dailyEnabled: Boolean,
    onDailyEnabledChange: (Boolean) -> Unit,
    syncTimes: List<LocalTime>,
    onEditSyncTime: (LocalTime) -> Unit,
    onRemoveSyncTime: (LocalTime) -> Unit,
    onAddSyncTime: () -> Unit,
    canAddSyncTime: Boolean,
    hasGarminKey: Boolean,
    onConfigureGarmin: () -> Unit,
    healthConnectAvailable: Boolean,
    healthConnectGranted: Boolean,
    onHealthConnectClick: () -> Unit,
    rememberedScaleName: String?,
    onOpenScaleDevice: () -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    backupStatusMessage: String?,
    backupStatusIsError: Boolean,
    languageLabel: String,
    onLanguageClick: () -> Unit,
) {
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val listItemColors = ListItemDefaults.colors(
        containerColor = Color.Transparent,
        headlineColor = Color(HomeDesignTokens.INK),
        supportingColor = Color(HomeDesignTokens.GRAPHITE),
    )
    val timeEditable = dailyEnabled && !busy
    var rangeMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(HomeDesignTokens.PAPER))
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SettingsGroup {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.setting_backfill_prefix), fontWeight = FontWeight.SemiBold)
                ExposedDropdownMenuBox(
                    expanded = rangeMenuExpanded,
                    onExpandedChange = { if (!busy) rangeMenuExpanded = it },
                ) {
                    TextButton(
                        enabled = !busy,
                        onClick = { rangeMenuExpanded = true },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    ) {
                        Text("$backfillDays", color = Color(HomeDesignTokens.SIGNAL), fontFamily = FontFamily.Monospace)
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = rangeMenuExpanded)
                    }
                    ExposedDropdownMenu(
                        expanded = rangeMenuExpanded,
                        onDismissRequest = { rangeMenuExpanded = false },
                        containerColor = Color(HomeDesignTokens.PAPER),
                    ) {
                        listOf(7, 15, 30).forEach { days ->
                            DropdownMenuItem(
                                text = { Text("$days ${stringResource(R.string.setting_backfill_suffix)}") },
                                onClick = { rangeMenuExpanded = false; onSelectBackfillDays(days) },
                            )
                        }
                    }
                }
                Text(stringResource(R.string.setting_backfill_suffix), fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                IconButton(
                    enabled = !busy,
                    onClick = onBackfillSync,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_sync_now),
                        tint = if (busy) {
                            Color(HomeDesignTokens.GRAPHITE).copy(alpha = 0.4f)
                        } else {
                            Color(HomeDesignTokens.INK)
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        SettingsGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = if (dailyEnabled) 0.dp else 6.dp,
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.setting_auto_sync_title),
                    color = Color(HomeDesignTokens.INK),
                    fontWeight = FontWeight.SemiBold,
                )
                Switch(
                    checked = dailyEnabled,
                    enabled = !busy,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Color(HomeDesignTokens.SIGNAL),
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(HomeDesignTokens.HAIRLINE),
                    ),
                    onCheckedChange = onDailyEnabledChange,
                )
            }
            if (dailyEnabled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 12.dp, top = 0.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        syncTimes.forEach { slot ->
                            val canRemove = syncTimes.size > 1
                            InputChip(
                                selected = true,
                                enabled = timeEditable,
                                onClick = { onEditSyncTime(slot) },
                                label = { Text(timeFormatter.format(slot), fontSize = 13.sp) },
                                trailingIcon = if (canRemove) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.cd_remove_time),
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable(enabled = timeEditable) {
                                                    onRemoveSyncTime(slot)
                                                },
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                    TextButton(
                        enabled = timeEditable && canAddSyncTime,
                        onClick = onAddSyncTime,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.cd_add_time),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(stringResource(R.string.action_add), fontSize = 12.sp)
                    }
                }
            }
        }

        SettingsGroup(title = stringResource(R.string.settings_section_services)) {
            val garminStatus = if (hasGarminKey) ServiceStatus.Connected else ServiceStatus.NeedsAttention
            ListItem(
                modifier = Modifier.clickable(enabled = !busy, onClick = onConfigureGarmin),
                colors = listItemColors,
                headlineContent = {
                    Text(stringResource(R.string.setting_garmin_title), fontWeight = FontWeight.SemiBold)
                },
                supportingContent = {
                    Text(
                        text = stringResource(
                            if (hasGarminKey) R.string.setting_garmin_saved else R.string.setting_garmin_missing,
                        ),
                        fontSize = 12.sp,
                    )
                },
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ServiceStatusBadge(
                            text = stringResource(
                                if (hasGarminKey) R.string.status_connected else R.string.status_needs_config,
                            ),
                            color = serviceStatusColor(garminStatus),
                        )
                        IconButton(
                            enabled = !busy,
                            onClick = onConfigureGarmin,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_swap_sync),
                                contentDescription = stringResource(R.string.cd_swap_key),
                                tint = serviceStatusColor(garminStatus),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                },
            )
            HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))

            val hcStatus = when {
                !healthConnectAvailable -> ServiceStatus.Unavailable
                healthConnectGranted -> ServiceStatus.Connected
                else -> ServiceStatus.NeedsAttention
            }
            val hcColor = serviceStatusColor(hcStatus)
            val hcStatusText = stringResource(
                when (hcStatus) {
                    ServiceStatus.Connected -> R.string.status_connected
                    ServiceStatus.NeedsAttention -> R.string.status_needs_auth
                    ServiceStatus.Unavailable -> R.string.status_unavailable
                    ServiceStatus.NotSet -> R.string.status_not_set
                },
            )
            ListItem(
                modifier = Modifier.clickable(
                    enabled = healthConnectAvailable && !busy,
                    onClick = onHealthConnectClick,
                ),
                colors = listItemColors,
                headlineContent = {
                    Text(stringResource(R.string.setting_hc_title), fontWeight = FontWeight.SemiBold)
                },
                supportingContent = {
                    Text(
                        text = stringResource(
                            when {
                                !healthConnectAvailable -> R.string.setting_hc_unavailable
                                healthConnectGranted -> R.string.setting_hc_granted
                                else -> R.string.setting_hc_missing
                            },
                        ),
                        fontSize = 12.sp,
                    )
                },
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ServiceStatusBadge(text = hcStatusText, color = hcColor)
                        IconButton(
                            enabled = healthConnectAvailable && !busy,
                            onClick = onHealthConnectClick,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (healthConnectGranted) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.Lock
                                },
                                contentDescription = stringResource(
                                    if (healthConnectGranted) {
                                        R.string.cd_open_health_connect
                                    } else {
                                        R.string.cd_grant_permissions
                                    },
                                ),
                                tint = hcColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                },
            )
            HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))

            val scaleStatus = if (rememberedScaleName != null) {
                ServiceStatus.Connected
            } else {
                ServiceStatus.NotSet
            }
            ListItem(
                modifier = Modifier.clickable(onClick = onOpenScaleDevice),
                colors = listItemColors,
                headlineContent = {
                    Text(stringResource(R.string.setting_scale_page_title), fontWeight = FontWeight.SemiBold)
                },
                supportingContent = {
                    Text(
                        text = rememberedScaleName ?: stringResource(R.string.setting_scale_device_none),
                        fontSize = 12.sp,
                    )
                },
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ServiceStatusBadge(
                            text = stringResource(
                                if (rememberedScaleName != null) {
                                    R.string.status_connected
                                } else {
                                    R.string.status_not_set
                                },
                            ),
                            color = serviceStatusColor(scaleStatus),
                        )
                        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.setting_scale_page_title),
                            tint = Color(HomeDesignTokens.GRAPHITE),
                            modifier = Modifier.size(20.dp),
                        ) }
                    }
                },
            )
        }

        SettingsGroup(title = stringResource(R.string.settings_section_backup)) {
            ListItem(
                modifier = Modifier.clickable(enabled = !busy, onClick = onExportBackup),
                colors = listItemColors,
                headlineContent = {
                    Text(stringResource(R.string.setting_backup_export_title), fontWeight = FontWeight.SemiBold)
                },
                supportingContent = {
                    Text(stringResource(R.string.setting_backup_export_subtitle), fontSize = 12.sp)
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = stringResource(R.string.setting_backup_export_title),
                        tint = Color(HomeDesignTokens.INK),
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
            HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))
            ListItem(
                modifier = Modifier.clickable(enabled = !busy, onClick = onRestoreBackup),
                colors = listItemColors,
                headlineContent = {
                    Text(stringResource(R.string.setting_backup_restore_title), fontWeight = FontWeight.SemiBold)
                },
                supportingContent = {
                    Text(stringResource(R.string.setting_backup_restore_subtitle), fontSize = 12.sp)
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.setting_backup_restore_title),
                        tint = Color(HomeDesignTokens.INK),
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
            backupStatusMessage?.let { statusText ->
                HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))
                Text(
                    text = statusText,
                    color = if (backupStatusIsError) Color(HomeDesignTokens.SIGNAL) else Color(HomeDesignTokens.GRAPHITE),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        SettingsGroup {
            ListItem(
                modifier = Modifier.clickable(enabled = !busy, onClick = onLanguageClick),
                colors = listItemColors,
                headlineContent = {
                    Text(stringResource(R.string.setting_language_title), fontWeight = FontWeight.SemiBold)
                },
                supportingContent = {
                    Text(languageLabel, fontSize = 12.sp)
                },
                trailingContent = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.setting_language_title),
                        tint = Color(HomeDesignTokens.GRAPHITE),
                    )
                },
            )
        }
    }
}

@Composable
private fun SettingsGroup(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) {
            Text(
                text = title,
                color = Color(HomeDesignTokens.GRAPHITE),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth().background(Color(HomeDesignTokens.STONE)),
            content = content,
        )
        HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))
    }
}

@Composable
private fun ServiceStatusBadge(
    text: String,
    color: Color,
) {
    Row(
        modifier = Modifier
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(color),
        )
        Text(
            text = text,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

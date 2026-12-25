package dev.synapsehealth.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.synapsehealth.R
import dev.synapsehealth.data.local.RememberedScaleDevice
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import dev.synapsehealth.scale.drivers.AfuA1Driver
import dev.synapsehealth.scale.drivers.AfuB1Driver
import dev.synapsehealth.scale.drivers.MiScaleDriver
import dev.synapsehealth.scale.drivers.MiScaleS400Driver
import dev.synapsehealth.home.HomeDesignTokens
import androidx.compose.ui.graphics.Color

private data class ScaleModelOption(
    val driverId: String?,
    val labelRes: Int,
)

private val scaleModelOptions = listOf(
    ScaleModelOption(null, R.string.scale_model_auto),
    ScaleModelOption(MiScaleS400Driver.DRIVER_ID, R.string.scale_model_xiaomi_s400),
    ScaleModelOption(MiScaleDriver.DRIVER_ID, R.string.scale_model_xiaomi_mi),
    ScaleModelOption(AfuA1Driver.DRIVER_ID, R.string.scale_model_afu_a1),
    ScaleModelOption(AfuB1Driver.DRIVER_ID, R.string.scale_model_afu_b1),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScaleDeviceSettingsContent(
    modifier: Modifier = Modifier,
    profile: ScaleUserProfile?,
    onEditProfile: () -> Unit,
    remembered: RememberedScaleDevice?,
    onForgetDevice: () -> Unit,
    selectedDriverId: String?,
    onSelectDriverId: (String?) -> Unit,
    s400BindKey: String?,
    onEditS400Key: () -> Unit,
) {
    val listItemColors = ListItemDefaults.colors(
        containerColor = Color(HomeDesignTokens.PAPER),
        headlineColor = Color(HomeDesignTokens.INK),
        supportingColor = Color(HomeDesignTokens.GRAPHITE),
    )
    var modelMenuExpanded by remember { mutableStateOf(false) }
    val selectedOption = scaleModelOptions.firstOrNull { it.driverId == selectedDriverId }
        ?: scaleModelOptions.first()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(HomeDesignTokens.PAPER))
            .verticalScroll(rememberScrollState()),
    ) {
        ListItem(
            colors = listItemColors,
            headlineContent = {
                Text(stringResource(R.string.setting_scale_profile_title), fontWeight = FontWeight.SemiBold)
            },
            supportingContent = {
                if (profile != null) {
                    val sexLabel = stringResource(
                        if (profile.sex == BiologicalSex.MALE) R.string.sex_male else R.string.sex_female,
                    )
                    Text(stringResource(R.string.setting_scale_profile_value, profile.heightCm, profile.birthYear, sexLabel))
                } else {
                    Text(stringResource(R.string.setting_scale_profile_missing))
                }
            },
            trailingContent = {
                IconButton(onClick = onEditProfile) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = stringResource(R.string.cd_edit_scale_profile),
                        tint = Color(HomeDesignTokens.SIGNAL),
                    )
                }
            },
        )
        HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))

        ListItem(
            colors = listItemColors,
            headlineContent = {
                Text(stringResource(R.string.setting_scale_device_title), fontWeight = FontWeight.SemiBold)
            },
            supportingContent = {
                val device = remembered
                if (device != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(device.name.ifBlank { device.driverId })
                        Text(
                            text = stringResource(R.string.setting_scale_device_mac, device.macAddress),
                            color = Color(HomeDesignTokens.GRAPHITE),
                        )
                    }
                } else {
                    Text(stringResource(R.string.setting_scale_device_none))
                }
            },
            trailingContent = {
                if (remembered != null) {
                    IconButton(onClick = onForgetDevice) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = stringResource(R.string.cd_forget_scale),
                            tint = FlexokiColors.Red,
                        )
                    }
                }
            },
        )
        HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ExposedDropdownMenuBox(
                expanded = modelMenuExpanded,
                onExpandedChange = { modelMenuExpanded = it },
            ) {
                OutlinedTextField(
                    value = stringResource(selectedOption.labelRes),
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    label = { Text(stringResource(R.string.setting_scale_model_title)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelMenuExpanded) },
                )
                ExposedDropdownMenu(
                    expanded = modelMenuExpanded,
                    onDismissRequest = { modelMenuExpanded = false },
                    containerColor = Color(HomeDesignTokens.PAPER),
                ) {
                    scaleModelOptions.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.labelRes)) },
                            onClick = {
                                modelMenuExpanded = false
                                onSelectDriverId(option.driverId)
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                        )
                    }
                }
            }
            Text(
                text = stringResource(
                    if (selectedOption.driverId == MiScaleS400Driver.DRIVER_ID) {
                        R.string.setting_scale_model_s400_hint
                    } else {
                        R.string.setting_scale_model_auto_hint
                    },
                ),
                color = Color(HomeDesignTokens.GRAPHITE),
            )
        }

        if (selectedDriverId == MiScaleS400Driver.DRIVER_ID) {
            HorizontalDivider(color = Color(HomeDesignTokens.HAIRLINE))
            ListItem(
                colors = listItemColors,
                headlineContent = {
                    Text(stringResource(R.string.setting_s400_key_title), fontWeight = FontWeight.SemiBold)
                },
                supportingContent = {
                    Text(
                        stringResource(
                            if (s400BindKey != null) R.string.setting_s400_key_saved else R.string.setting_s400_key_empty,
                        ),
                    )
                },
                trailingContent = {
                    IconButton(onClick = onEditS400Key) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.setting_s400_key_title),
                            tint = Color(HomeDesignTokens.SIGNAL),
                        )
                    }
                },
            )
        }
    }
}

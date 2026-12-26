package com.amidexe.smplbike

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CaretRight
import java.text.NumberFormat

private enum class BatteryEditor(val title: Int) {
    Capacity(R.string.battery_capacity),
    Discharge(R.string.battery_discharge),
    Cutoffs(R.string.battery_cutoffs),
}

@Composable
internal fun BatterySettingsScreen(model: DashboardModel, modifier: Modifier) {
    LaunchedEffect(model.connection.state, model.demo, model.profileBusy) {
        if (model.canReadBattery && model.batteryStatus == BatteryApplyStatus.Offline) model.loadBatteryFromController()
    }
    val controller = model.controllerBattery
    var choice by rememberSaveable { mutableStateOf<BatteryPack?>(null) }
    val pack = choice ?: controller?.pack ?: BatteryPack.V36
    val profile = model.batteryProfile(pack)
    val defaults = model.defaultBatteryProfile(pack)
    var editing by rememberSaveable(pack) { mutableStateOf<BatteryEditor?>(null) }
    val enabled = !model.batteryBusy
    val colors = MaterialTheme.colorScheme
    val status = model.batteryStatus
    val maximumCurrent = model.batteryCurrentCeiling
    val voltageBlocked = controller != null && pack.chargedVolts > controller.compatibleVoltage
    val currentBlocked = maximumCurrent != null && profile.dischargeAmps?.let { it > maximumCurrent } == true
    val cutoffBlocked = controller != null && profile.cutEnd < controller.minInput
    val canApply = profile.complete && profile.validFor(pack) && model.canApplyBattery &&
        !voltageBlocked && !currentBlocked && !cutoffBlocked

    SettingsColumn(modifier) {
        if (controller != null) {
            val label = controller.pack?.let { "${it.label} · " }.orEmpty()
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(t(R.string.battery_on_controller), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Text(t(R.string.battery_active_pack, label, controller.cells,
                    batteryInput(controller.profile.capacityAh), batteryInput(controller.profile.dischargeAmps)),
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        RideChoices(BatteryPack.entries.map { it.label }, pack.ordinal, { if (enabled) choice = BatteryPack.entries[it] }, Role.RadioButton)
        Text(t(R.string.battery_pack_details, pack.cells, batteryInput(pack.chargedVolts)),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp))
        SettingsGroup {
            BatterySettingRow(BatteryEditor.Capacity, profile.capacityAh?.let { "${batteryInput(it)} ${t(R.string.unit_ah)}" }, enabled) {
                editing = BatteryEditor.Capacity
            }
            BatterySettingsDivider()
            BatterySettingRow(BatteryEditor.Discharge, profile.dischargeAmps?.let { "${batteryInput(it)} ${t(R.string.unit_a)}" }, enabled) {
                editing = BatteryEditor.Discharge
            }
            BatterySettingsDivider()
            BatterySettingRow(BatteryEditor.Cutoffs,
                t(R.string.battery_cutoff_range, batteryInput(profile.cutStart), batteryInput(profile.cutEnd)), enabled) {
                editing = BatteryEditor.Cutoffs
            }
        }
        val message = when {
            voltageBlocked -> t(R.string.battery_voltage_block, batteryInput(pack.chargedVolts), batteryInput(controller?.compatibleVoltage))
            currentBlocked -> t(R.string.battery_current_block, batteryInput(maximumCurrent))
            cutoffBlocked -> t(R.string.battery_cutoff_block, batteryInput(controller?.minInput))
            status == BatteryApplyStatus.Loading -> t(R.string.battery_reading)
            status == BatteryApplyStatus.Applying -> t(R.string.battery_applying)
            status == BatteryApplyStatus.Applied && controller?.pack == pack &&
                profile.sameSettings(controller.profile) -> t(R.string.battery_applied)
            status == BatteryApplyStatus.StationaryRequired -> t(R.string.battery_stationary)
            status == BatteryApplyStatus.MeasuredVoltage -> t(R.string.battery_measured_voltage)
            status == BatteryApplyStatus.Restored -> t(R.string.battery_restored)
            status == BatteryApplyStatus.InvalidProfile -> t(R.string.battery_invalid_profile)
            status == BatteryApplyStatus.Unsupported -> t(R.string.battery_unsupported)
            status == BatteryApplyStatus.Unconfirmed -> t(R.string.battery_unconfirmed)
            model.workouts.active != null -> t(R.string.battery_end_workout)
            controller == null -> t(R.string.battery_connect)
            else -> null
        }
        if (message != null) {
            Text(message, style = MaterialTheme.typography.bodySmall,
                color = if (voltageBlocked || currentBlocked || cutoffBlocked) colors.error else colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!profile.sameSettings(defaults)) {
                TextButton(enabled = enabled, onClick = { model.saveBatteryProfile(pack, defaults) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(t(R.string.battery_reset_profile))
                }
            }
            Button(enabled = canApply, onClick = { model.applyBattery(pack, profile) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text(t(R.string.profile_apply))
            }
        }
        if (controller == null && model.canReadBattery && enabled) {
            TextButton(onClick = model::loadBatteryFromController) { Text(t(R.string.battery_read_controller)) }
        }
    }

    editing?.let { editor ->
        BatteryEditDialog(editor, pack, profile, onDismiss = { editing = null }) { updated ->
            model.saveBatteryProfile(pack, updated)
            editing = null
        }
    }
}

@Composable
private fun BatterySettingRow(field: BatteryEditor, reading: String?, enabled: Boolean, open: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    ListItem(
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = open),
        headlineContent = { Text(t(field.title), style = MaterialTheme.typography.bodyMedium) },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(reading ?: t(R.string.battery_enter_value), style = MaterialTheme.typography.bodyMedium, color = muted)
                Icon(PhosphorIcons.Regular.CaretRight, null, tint = muted)
            }
        },
        colors = settingsRowColors(),
    )
}

@Composable
private fun BatterySettingsDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BikeDividerAlpha))
}

@Composable
private fun BatteryEditDialog(
    editor: BatteryEditor,
    pack: BatteryPack,
    profile: BatteryProfile,
    onDismiss: () -> Unit,
    save: (BatteryProfile) -> Unit,
) {
    val label = when (editor) {
        BatteryEditor.Capacity -> R.string.capacity_ah
        BatteryEditor.Discharge -> R.string.battery_discharge_limit_a
        BatteryEditor.Cutoffs -> R.string.power_reduction_starts_v
    }
    var first by rememberSaveable(editor, pack) {
        mutableStateOf(batteryInput(when (editor) {
            BatteryEditor.Capacity -> profile.capacityAh
            BatteryEditor.Discharge -> profile.dischargeAmps
            BatteryEditor.Cutoffs -> profile.cutStart
        }))
    }
    var second by rememberSaveable(editor, pack) { mutableStateOf(batteryInput(profile.cutEnd)) }
    val parsed = batteryNumber(first)
    val draft = when (editor) {
        BatteryEditor.Capacity -> profile.copy(capacityAh = parsed)
        BatteryEditor.Discharge -> profile.copy(dischargeAmps = parsed)
        BatteryEditor.Cutoffs -> profile.copy(cutStart = parsed ?: Double.NaN, cutEnd = batteryNumber(second) ?: Double.NaN)
    }
    val valid = draft.validFor(pack) && (first.isBlank() || parsed != null)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t(editor.title), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BatteryNumberField(label, first) { first = it }
                if (editor == BatteryEditor.Cutoffs) {
                    BatteryNumberField(R.string.final_cutoff_v, second) { second = it }
                }
                val hint = if (editor != BatteryEditor.Cutoffs) R.string.battery_limits_hint else
                    R.string.battery_invalid_profile.takeIf { !valid }
                hint?.let {
                    Text(t(it), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { save(draft) }) { Text(t(R.string.done)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t(R.string.cancel)) } },
    )
}

private fun batteryNumber(text: String) = text.replace(',', '.').toDoubleOrNull()

private fun batteryInput(number: Double?): String = number?.let {
    NumberFormat.getNumberInstance(BuddyPresentation.language.locale).apply {
        isGroupingUsed = false
        maximumFractionDigits = 3
    }.format(it)
}.orEmpty()

@Composable
private fun BatteryNumberField(label: Int, text: String, edit: (String) -> Unit) {
    OutlinedTextField(text, { value -> edit(value.filter { it in '0'..'9' || it == '.' || it == ',' }.take(8)) },
        singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text(t(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

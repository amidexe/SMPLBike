package com.amidexe.smplbike

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
internal fun ControllerOdometerEditor(model: DashboardModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    val meters = model.telemetry?.odometerMeters
    val us = BuddyPresentation.units == BuddyUnits.US
    val metersPerUnit = BigDecimal(if (us) "1609.344" else "1000")
    TextButton(enabled = meters != null && model.canEditControllerOdometer, onClick = {
        if (meters != null) {
            input = BigDecimal.valueOf(meters).divide(metersPerUnit, 4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            open = true
        }
    }) { Text(t(R.string.odometer_edit)) }
    model.odometerStatus?.let { status ->
        val label = when (status) {
            ProfileStatus.Applied -> R.string.odometer_verified
            ProfileStatus.StationaryRequired -> R.string.odometer_stationary
            else -> R.string.odometer_unconfirmed
        }
        Text(t(label))
    }
    if (open) {
        val target = input.trim().replace(',', '.').takeIf { it.matches(Regex("[0-9]+(\\.[0-9]*)?")) }
            ?.toBigDecimalOrNull()?.let { value ->
            runCatching { value.multiply(metersPerUnit).setScale(0, RoundingMode.HALF_UP).longValueExact() }
                .getOrNull()?.takeIf { it in 0..0xffffffffL }
        }
        AlertDialog(onDismissRequest = { open = false }, title = { Text(t(R.string.odometer_edit)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { input = it.take(18) }, singleLine = true,
                        label = { Text(t(R.string.odometer_value, if (us) "mi" else "km")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Text(t(R.string.odometer_save_hint))
                }
            },
            confirmButton = {
                TextButton(enabled = target != null && model.canEditControllerOdometer, onClick = {
                    if (target != null) model.setControllerOdometer(target)
                    open = false
                }) { Text(t(R.string.odometer_edit_write)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(t(R.string.cancel)) } })
    }
}

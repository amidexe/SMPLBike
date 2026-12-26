package com.amidexe.smplbike

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.Archive
import com.adamglin.phosphoricons.regular.BatteryHigh
import com.adamglin.phosphoricons.regular.Bicycle
import com.adamglin.phosphoricons.regular.Gauge
import com.adamglin.phosphoricons.regular.Gear
import com.adamglin.phosphoricons.regular.Heart
import com.adamglin.phosphoricons.regular.Info
import com.adamglin.phosphoricons.regular.LockKey
import com.adamglin.phosphoricons.regular.Palette
import com.adamglin.phosphoricons.regular.SpeakerHigh
import com.adamglin.phosphoricons.regular.Translate
import com.adamglin.phosphoricons.regular.Wrench

@Composable
internal fun SettingsColumn(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
internal fun SettingsMenu(
    modifier: Modifier,
    bike: () -> Unit,
    service: () -> Unit,
    workouts: () -> Unit,
    voice: () -> Unit,
    app: () -> Unit,
    diagnostics: () -> Unit,
    about: () -> Unit,
    backup: () -> Unit,
) {
    SettingsColumn(modifier) {
        SettingsGroup {
            SettingsLink(t(R.string.bike_tab), PhosphorIcons.Regular.Bicycle, onClick = bike)
            SettingsGroupDivider()
            SettingsLink(t(R.string.controller_service), PhosphorIcons.Regular.Wrench, onClick = service)
            SettingsGroupDivider()
            SettingsLink(t(R.string.workout_settings), PhosphorIcons.Regular.Heart, onClick = workouts)
            SettingsGroupDivider()
            SettingsLink(t(R.string.ride_voice_settings), PhosphorIcons.Regular.SpeakerHigh, onClick = voice)
        }
        SettingsGroup {
            SettingsLink(t(R.string.settings_app), PhosphorIcons.Regular.Gear, onClick = app)
            SettingsGroupDivider()
            SettingsLink(t(R.string.backup_title), PhosphorIcons.Regular.Archive, onClick = backup)
            SettingsGroupDivider()
            SettingsLink(t(R.string.bike_diagnostics), PhosphorIcons.Regular.Gauge, onClick = diagnostics)
            SettingsGroupDivider()
            SettingsLink(t(R.string.about_nwt), PhosphorIcons.Regular.Info, onClick = about)
        }
    }
}

private enum class RideVoiceField(val title: Int) {
    Distance(R.string.ride_voice_distance), Speed(R.string.ride_voice_speed),
}

@Composable
internal fun RideVoicePreferencesScreen(model: DashboardModel, modifier: Modifier) {
    var field by rememberSaveable { mutableStateOf<RideVoiceField?>(null) }
    val settings = model.rideVoice
    fun distanceLabel(km: Int) = if (km == 0) t(R.string.off) else "$km ${t(R.string.unit_km)}"
    fun speedLabel(kmh: Int) = if (kmh == 0) t(R.string.off) else "$kmh ${t(R.string.unit_km_h)}"
    SettingsColumn(modifier) {
        SettingsGroup {
            SettingsLink(t(R.string.ride_voice_distance), PhosphorIcons.Regular.Gauge, distanceLabel(settings.distanceKm)) {
                field = RideVoiceField.Distance
            }
            SettingsGroupDivider()
            SettingsLink(t(R.string.ride_voice_speed), PhosphorIcons.Regular.Gauge, speedLabel(settings.speedKmh)) {
                field = RideVoiceField.Speed
            }
            SettingsGroupDivider()
            SettingsToggle(t(R.string.ride_voice_heat), settings.motorTemperature, { enabled ->
                model.updateRideVoice(settings.copy(motorTemperature = enabled))
            })
        }
        Text(t(R.string.ride_voice_listen), style = MaterialTheme.typography.titleMedium)
        SettingsGroup {
            SettingsLink(t(R.string.ride_voice_connected), PhosphorIcons.Regular.SpeakerHigh) {
                model.previewRideVoice(RideVoiceCue.ConnectionEstablished)
            }
            SettingsGroupDivider()
            SettingsLink(t(R.string.ride_voice_workout_started), PhosphorIcons.Regular.SpeakerHigh) {
                model.previewRideVoice(RideVoiceCue.WorkoutStarted)
            }
            SettingsGroupDivider()
            SettingsLink(t(R.string.distance), PhosphorIcons.Regular.SpeakerHigh) {
                model.previewRideVoice(RideVoiceCue.distance(settings.distanceKm) ?: RideVoiceCue.Distance1)
            }
            SettingsGroupDivider()
            SettingsLink(t(R.string.speed), PhosphorIcons.Regular.SpeakerHigh) {
                model.previewRideVoice(RideVoiceCue.speed(settings.speedKmh) ?: RideVoiceCue.Speed20)
            }
            SettingsGroupDivider()
            SettingsLink(t(R.string.ride_voice_motor_heating), PhosphorIcons.Regular.SpeakerHigh) {
                model.previewRideVoice(RideVoiceCue.MotorHeating)
            }
            SettingsGroupDivider()
            SettingsLink(t(R.string.ride_panel_motor_overheating), PhosphorIcons.Regular.SpeakerHigh) {
                model.previewRideVoice(RideVoiceCue.MotorOverheating)
            }
        }
    }
    field?.let { selected ->
        val isDistance = selected == RideVoiceField.Distance
        val options = if (isDistance) voiceDistanceOptions else voiceSpeedOptions
        val current = if (isDistance) settings.distanceKm else settings.speedKmh
        AlertDialog(
            onDismissRequest = { field = null },
            title = { Text(t(selected.title)) },
            text = {
                Column {
                    options.forEach { option ->
                        ChoiceRow(if (isDistance) distanceLabel(option) else speedLabel(option), current == option) {
                            model.updateRideVoice(if (isDistance) settings.copy(distanceKm = option) else settings.copy(speedKmh = option))
                            field = null
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { field = null }) { Text(t(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun ControllerServiceMenu(
    modifier: Modifier,
    motor: () -> Unit,
    battery: () -> Unit,
    encoder: () -> Unit,
    importConfig: () -> Unit,
    changePin: () -> Unit,
) {
    SettingsColumn(modifier) {
        SettingsGroup {
            SettingsLink(t(R.string.motor), PhosphorIcons.Regular.Wrench, onClick = motor)
            SettingsGroupDivider()
            SettingsLink(t(R.string.battery), PhosphorIcons.Regular.BatteryHigh, onClick = battery)
            SettingsGroupDivider()
            SettingsLink(t(R.string.encoder_calibration), PhosphorIcons.Regular.Gauge, onClick = encoder)
            SettingsGroupDivider()
            SettingsLink(t(R.string.m600_config_import), PhosphorIcons.Regular.Archive, onClick = importConfig)
        }
        SettingsGroup {
            SettingsLink(t(R.string.service_pin_change), PhosphorIcons.Regular.LockKey, onClick = changePin)
        }
    }
}

@Composable
internal fun M600ConfigImportScreen(model: DashboardModel, modifier: Modifier, openEncoder: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val preset = model.m600ConfigPreset
    val status = model.m600ConfigStatus
    val busy = status == M600ConfigStatus.Writing
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.openM600Config(uri)
    }
    val view = LocalView.current
    DisposableEffect(view, busy) {
        val keepScreenOn = view.keepScreenOn
        if (busy) view.keepScreenOn = true
        onDispose { view.keepScreenOn = keepScreenOn }
    }
    SettingsColumn(modifier) {
        if (preset != null) {
            val battery = preset.battery.profile
            SettingsGroup(preset.name) {
                ListItem(headlineContent = { Text(t(R.string.m600_config_battery, preset.battery.cells,
                    format(battery.cutStart), format(battery.cutEnd))) })
                ListItem(headlineContent = { Text(t(R.string.m600_config_current, format(preset.motorAmps.toDouble()), format(battery.dischargeAmps))) })
                ListItem(headlineContent = { Text(t(R.string.m600_config_throttle, format(preset.throttleStart, 2), format(preset.throttleEnd, 2))) })
                if (preset.temperatureType == 5) ListItem(headlineContent = {
                    Text(t(R.string.m600_config_temperature, preset.temperatureResistance, format(preset.temperatureBeta.toDouble(), 0)))
                })
            }
        }
        val message = when (status) {
            M600ConfigStatus.Idle -> if (preset == null) R.string.m600_config_choose_prompt else R.string.m600_config_ready
            M600ConfigStatus.FileInvalid -> R.string.m600_config_file_invalid
            M600ConfigStatus.Writing -> R.string.m600_config_writing
            M600ConfigStatus.Applied -> R.string.m600_config_applied
            M600ConfigStatus.Unsupported -> R.string.m600_config_unsupported
            M600ConfigStatus.StationaryRequired -> R.string.m600_config_stationary
            M600ConfigStatus.BatteryVoltage -> R.string.m600_config_voltage
            M600ConfigStatus.Throttle -> R.string.m600_config_throttle_error
            M600ConfigStatus.Unconfirmed -> R.string.m600_config_unconfirmed
        }
        Text(t(message), style = MaterialTheme.typography.bodyMedium)
        if (!busy) {
            if (status == M600ConfigStatus.Applied) Button(onClick = openEncoder) {
                Text(t(R.string.encoder_calibration))
            } else if (preset != null) Button(enabled = model.canEditControllerOdometer, onClick = { confirm = true }) {
                Text(t(R.string.m600_config_write))
            }
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text(t(R.string.m600_config_choose)) }
        }
    }
    if (confirm && preset != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(t(R.string.m600_config_write)) },
        text = { Text(t(R.string.m600_config_confirm)) },
        confirmButton = {
            TextButton(enabled = model.canEditControllerOdometer, onClick = {
                confirm = false
                model.applyM600Config()
            }) { Text(t(R.string.m600_config_write)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(t(R.string.cancel)) } },
    )
}

@Composable
internal fun EncoderCalibrationScreen(model: DashboardModel, modifier: Modifier) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val calibration = model.encoderCalibration
    val busy = model.encoderCalibrationBusy
    val connected = !model.demo && model.connection.state == LinkState.Live
    val view = LocalView.current
    DisposableEffect(view, busy) {
        val keepScreenOn = view.keepScreenOn
        if (busy) view.keepScreenOn = true
        onDispose { view.keepScreenOn = keepScreenOn }
    }
    SettingsColumn(modifier) {
        val status = when {
            busy && calibration.stage == EncoderCalibrationStage.Detecting -> R.string.encoder_detecting
            busy -> R.string.encoder_saving
            !connected -> R.string.encoder_connect
            else -> when (calibration.stage) {
                EncoderCalibrationStage.Saved -> R.string.encoder_saved
                EncoderCalibrationStage.Unsupported -> R.string.encoder_unsupported
                EncoderCalibrationStage.StationaryRequired -> R.string.encoder_stationary
                EncoderCalibrationStage.DetectionFailed -> R.string.encoder_detection_failed
                EncoderCalibrationStage.SaveUnconfirmed -> R.string.encoder_save_unconfirmed
                else -> R.string.encoder_preparation
            }
        }
        Text(t(status), style = MaterialTheme.typography.bodyMedium)
        val measurement = calibration.measurement
        if (connected && measurement != null) {
            val settings = measurement.settings
            SettingsGroup {
                ListItem(headlineContent = { Text(t(R.string.diagnostics_encoder_offset)) },
                    trailingContent = { Text("${format(settings.offsetDegrees.toDouble())}°") })
                SettingsGroupDivider()
                ListItem(headlineContent = { Text(t(R.string.encoder_ratio)) },
                    trailingContent = { Text(format(settings.ratio.toDouble())) })
                SettingsGroupDivider()
                ListItem(headlineContent = { Text(t(R.string.encoder_direction)) }, trailingContent = {
                    Text(t(if (settings.inverted) R.string.encoder_reversed else R.string.encoder_normal))
                })
            }
        }
        if (connected && !busy) {
            val canSave = measurement != null && calibration.stage != EncoderCalibrationStage.Saved
            Button(enabled = model.canEditControllerOdometer, onClick = {
                if (canSave) model.saveEncoder() else confirm = true
            }) {
                Text(t(if (canSave) R.string.encoder_save else R.string.encoder_detect))
            }
        }
    }
    if (confirm && connected) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(t(R.string.encoder_calibration)) },
        text = { Text(t(R.string.encoder_confirm)) },
        confirmButton = {
            TextButton(enabled = model.canEditControllerOdometer, onClick = {
                confirm = false
                model.detectEncoder()
            }) { Text(t(R.string.encoder_detect)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(t(R.string.cancel)) } },
    )
}

private enum class AppPreference(val title: Int) {
    Theme(R.string.appearance), Language(R.string.language), Units(R.string.measurement_units)
}

@Composable
internal fun AppPreferences(model: DashboardModel, modifier: Modifier) {
    var choice by rememberSaveable { mutableStateOf<AppPreference?>(null) }
    val language = BuddyPresentation.language
    val units = BuddyPresentation.units
    val languageLabel = { value: BuddyLanguage -> t(if (value == BuddyLanguage.Russian) R.string.russian else R.string.english) }
    val unitsLabel = { value: BuddyUnits -> t(if (value == BuddyUnits.Metric) R.string.metric_units else R.string.us_units) }
    SettingsColumn(modifier) {
        SettingsGroup {
            SettingsLink(t(R.string.appearance), PhosphorIcons.Regular.Palette, model.theme.label) { choice = AppPreference.Theme }
            SettingsGroupDivider()
            SettingsLink(t(R.string.language), PhosphorIcons.Regular.Translate, languageLabel(language)) { choice = AppPreference.Language }
            SettingsGroupDivider()
            SettingsLink(t(R.string.measurement_units), PhosphorIcons.Regular.Gauge, unitsLabel(units)) { choice = AppPreference.Units }
            SettingsGroupDivider()
            SettingsToggle(t(R.string.lock_portrait), model.portraitLocked, model::updatePortraitLock)
        }
        SettingsGroup {
            SettingsToggle(t(R.string.demo_ride), model.demo, model::setDemoEnabled,
                enabled = !model.profileBusy &&
                    (model.demo || model.workouts.active == null))
        }
    }
    choice?.let { field ->
        AlertDialog(
            onDismissRequest = { choice = null },
            title = { Text(t(field.title)) },
            text = {
                Column {
                    when (field) {
                        AppPreference.Theme -> ThemeMode.entries.forEach { theme ->
                            ChoiceRow(theme.label, theme == model.theme) { model.selectTheme(theme); choice = null }
                        }
                        AppPreference.Language -> BuddyLanguage.entries.forEach { option ->
                            ChoiceRow(languageLabel(option), option == language) { BuddyPresentation.selectLanguage(option); choice = null }
                        }
                        AppPreference.Units -> BuddyUnits.entries.forEach { option ->
                            ChoiceRow(unitsLabel(option), option == units) { BuddyPresentation.selectUnits(option); choice = null }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choice = null }) { Text(t(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun WorkoutSettings(
    model: DashboardModel,
    modifier: Modifier,
    chooseSensor: () -> Unit,
    editTarget: () -> Unit,
) {
    val units = BuddyPresentation.units
    val massUnit = t(if (units == BuddyUnits.US) R.string.unit_lb else R.string.unit_kg)
    val device = model.rememberedDevice(SensorProfile.HeartRate)
    var editWeight by rememberSaveable { mutableStateOf(false) }
    if (editWeight) RiderWeightDialog(model.riderWeightKg, units, massUnit, { editWeight = false }) {
        model.saveRiderWeight(it)
        editWeight = false
    }

    SettingsColumn(modifier) {
        SettingsGroup { WorkoutHealthSyncSetting(model.healthSync) }
        SettingsGroup {
            SettingsLink(t(R.string.heart_rate_sensor), PhosphorIcons.Regular.Heart, device?.displayName(SensorProfile.HeartRate), chooseSensor)
            SettingsGroupDivider()
            SettingsLink(t(R.string.settings_pulse_target), PhosphorIcons.Regular.Gauge,
                model.heartRateRange?.let { t(R.string.pulse_target_summary, it.low, it.high) }, editTarget)
            if (device != null) {
                if (!model.demo) {
                    SettingsGroupDivider()
                    SettingsToggle(t(R.string.settings_pulse_enabled), model.pulseEnabled, model::changePulseEnabled)
                }
                TextButton(onClick = model::forgetPulseDevice, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(t(R.string.forget_heart_rate_sensor))
                }
            }
        }
        SettingsGroup {
            SettingsLink(t(R.string.rider_weight), PhosphorIcons.Regular.Gauge,
                value(units.mass(model.riderWeightKg), massUnit)) { editWeight = true }
            if (model.canCalibratePedals) {
                SettingsGroupDivider()
                SettingsToggle(t(R.string.workout_calibration), model.pedalCalibrationEnabled, model::setMeasuredPedalCalibration,
                    detail = t(R.string.workout_calibration_description))
            }
        }
    }
}

@Composable
internal fun SettingsToggle(
    title: String,
    enabledValue: Boolean,
    change: (Boolean) -> Unit,
    detail: String? = null,
    enabled: Boolean = true,
) {
    ListItem(
        modifier = Modifier.toggleable(enabledValue, enabled = enabled, role = Role.Switch, onValueChange = change),
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyMedium) },
        supportingContent = detail?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
        trailingContent = { Switch(enabledValue, onCheckedChange = null, enabled = enabled) },
        colors = settingsRowColors(),
    )
}

@Composable
private fun WorkoutHealthSyncSetting(sync: WorkoutHealthSync) {
    val permissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { sync.sync() }
    val status = sync.status
    SettingsToggle("Health Connect", sync.enabled, sync::updateEnabled, detail = t(when (status) {
        HealthSyncStatus.Idle -> R.string.workout_health_sync_summary
        HealthSyncStatus.Syncing -> R.string.workout_exporting
        HealthSyncStatus.PermissionRequired -> R.string.workout_health_permission
        HealthSyncStatus.Unavailable -> R.string.workout_health_unavailable
        HealthSyncStatus.Failed -> R.string.workout_export_failed
    }))
    if (status == HealthSyncStatus.PermissionRequired || status == HealthSyncStatus.Failed) {
        TextButton(
            modifier = Modifier.padding(start = 7.dp),
            onClick = {
                if (status == HealthSyncStatus.PermissionRequired) permissions.launch(workoutHealthPermissions)
                else sync.sync()
            },
        ) {
            Text(t(if (status == HealthSyncStatus.PermissionRequired) R.string.workout_health_allow else R.string.workout_health_retry))
        }
    }
}

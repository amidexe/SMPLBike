package com.amidexe.smplbike

import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.Bluetooth
import com.adamglin.phosphoricons.regular.ChartLine
import com.adamglin.phosphoricons.regular.Gauge
import com.adamglin.phosphoricons.regular.Heart
import com.adamglin.phosphoricons.regular.ThermometerSimple
import com.adamglin.phosphoricons.regular.WarningCircle
import kotlinx.coroutines.delay
import kotlin.math.abs

internal enum class RideFocus(val titleRes: Int) {
    Speed(R.string.speed), Pulse(R.string.heart_rate), Power(R.string.workout_power_label),
    Distance(R.string.workout_live_distance), Motor(R.string.motor_temperature);

    fun withPulseAvailable(pulseAvailable: Boolean) = if (this == Pulse && !pulseAvailable) Speed else this
}

internal enum class RideScaleSource(val titleRes: Int, private val metric: RideFocus? = null) {
    FollowCenter(R.string.ride_scale_follow_center),
    Speed(R.string.speed, RideFocus.Speed),
    Pulse(R.string.heart_rate, RideFocus.Pulse),
    Power(R.string.workout_power_label, RideFocus.Power),
    Motor(R.string.motor_temperature, RideFocus.Motor),
    Hidden(R.string.ride_scale_hidden);

    fun resolve(center: RideFocus, pulseAvailable: Boolean = true): RideFocus? = when (this) {
        FollowCenter -> center.withPulseAvailable(pulseAvailable).takeUnless { it == RideFocus.Distance }
        else -> metric?.takeUnless { it == RideFocus.Pulse && !pulseAvailable }
    }
}

private enum class RideMenuSection { Overview, Readings, CenterReading, ScaleReading }

private val rideAssistControlHeight = 48.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RideFocusSheet(
    model: DashboardModel,
    showReadings: Boolean,
    dismiss: () -> Unit,
) {
    var section by remember { mutableStateOf(RideMenuSection.Overview) }
    val active = model.displayWorkouts.active
    var confirmCancel by rememberSaveable(active?.id) { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = BikeSheetRadius, topEnd = BikeSheetRadius),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        val title = t(when (section) {
            RideMenuSection.Overview -> R.string.ride_controls_title
            RideMenuSection.Readings -> R.string.ride_controls_display
            RideMenuSection.CenterReading -> R.string.ride_controls_center
            RideMenuSection.ScaleReading -> R.string.ride_controls_scale
        })
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.padding(start = 10.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge)
            when (section) {
                RideMenuSection.Overview -> {
                    SettingsGroup {
                        if (showReadings) {
                            SettingsLink(t(R.string.ride_controls_display), PhosphorIcons.Regular.Gauge, t(model.rideFocus.titleRes)) {
                                section = RideMenuSection.Readings
                            }
                            SettingsGroupDivider()
                        }
                        SettingsToggle(t(R.string.ride_voice_toggle), model.rideVoice.enabled, { enabled ->
                            model.updateRideVoice(model.rideVoice.copy(enabled = enabled))
                        })
                        SettingsGroupDivider()
                        SettingsToggle(t(R.string.ride_day_view), !model.rideDark, { daytime ->
                            model.updateRideDark(!daytime)
                        })
                    }
                }
                RideMenuSection.Readings -> {
                    SettingsGroup {
                        SettingsLink(t(R.string.ride_controls_center), PhosphorIcons.Regular.Gauge, t(model.rideFocus.titleRes)) {
                            section = RideMenuSection.CenterReading
                        }
                        SettingsGroupDivider()
                        SettingsLink(t(R.string.ride_controls_scale), PhosphorIcons.Regular.ChartLine, t(model.rideScaleSource.titleRes)) {
                            section = RideMenuSection.ScaleReading
                        }
                    }
                    if (model.rideScaleSource.resolve(model.rideFocus) != null) {
                        RideChoices(listOf(t(R.string.ride_controls_arc), t(R.string.ride_controls_line)),
                            if (model.rideLinearScale) 1 else 0, { model.updateRideScale(it == 1) },
                            Role.RadioButton, compact = true)
                    }
                    SettingsGroup {
                        SettingsToggle(t(R.string.ride_controls_brightness), model.rideMaxBrightness, model::updateRideBrightness)
                    }
                }
                RideMenuSection.CenterReading -> SettingsGroup {
                    RideFocus.entries.forEachIndexed { index, focus ->
                        if (index > 0) SettingsGroupDivider()
                        ChoiceRow(t(focus.titleRes), model.rideFocus == focus) {
                            model.updateRideFocus(focus)
                            section = RideMenuSection.Readings
                        }
                    }
                }
                RideMenuSection.ScaleReading -> SettingsGroup {
                    RideScaleSource.entries.forEachIndexed { index, source ->
                        if (index > 0) SettingsGroupDivider()
                        ChoiceRow(t(source.titleRes), model.rideScaleSource == source) {
                            model.updateRideScaleSource(source)
                            section = RideMenuSection.Readings
                        }
                    }
                }
            }
            if (section == RideMenuSection.Overview) {
                if (active != null) {
                    TextButton(onClick = { confirmCancel = true }, modifier = Modifier.align(Alignment.End)) {
                        Text(t(R.string.workout_cancel))
                    }
                }
            } else {
                val choosingReading = section == RideMenuSection.CenterReading || section == RideMenuSection.ScaleReading
                TextButton(onClick = {
                    if (choosingReading) section = RideMenuSection.Readings else dismiss()
                }) {
                    Icon(PhosphorIcons.Regular.ArrowLeft, null, Modifier.size(18.dp))
                    Text(t(if (choosingReading) R.string.ride_controls_back_to_readings else R.string.ride_controls_back),
                        Modifier.padding(start = 8.dp))
                }
            }
        }
        if (active != null && confirmCancel) {
            WorkoutDiscardDialog(
                dismiss = { confirmCancel = false },
                discard = { confirmCancel = false; model.cancelWorkout(); dismiss() },
            )
        }
    }
}

internal enum class RideAlertLevel { Normal, Warning, Critical }

private val DayRideColors = lightColorScheme(
    background = Color.White, onBackground = Color(0xFF101215),
    surface = Color.White, onSurface = Color(0xFF101215), onSurfaceVariant = Color(0xFF40464C),
    surfaceContainerLow = Color(0xFFF5F6F7), surfaceContainer = Color(0xFFEFF1F3),
    surfaceContainerHigh = Color(0xFFEBEDF0), surfaceContainerHighest = Color(0xFFE1E5E9),
    outline = Color(0xFF626A72), outlineVariant = Color(0xFFB5BBC1),
    primary = Color(0xFF171B20), onPrimary = Color.White,
    primaryContainer = Color(0xFFD7DCE1), onPrimaryContainer = Color(0xFF101215),
    primaryFixed = Color(0xFF171B20), onPrimaryFixed = Color.White,
    tertiary = Color(0xFF805000), error = Color(0xFFA52324),
)

private val NightRideColors = darkColorScheme(
    background = Color.Black, onBackground = Color(0xFFF4F5F6),
    surface = Color.Black, onSurface = Color(0xFFF4F5F6), onSurfaceVariant = Color(0xFFB1B6BB),
    surfaceContainerLow = Color(0xFF151618), surfaceContainer = Color(0xFF1C1E20),
    surfaceContainerHigh = Color(0xFF222427), surfaceContainerHighest = Color(0xFF2B2D30),
    outline = Color(0xFF9399A0), outlineVariant = Color(0xFF35383C),
    primary = Color(0xFFE2E5E8), onPrimary = Color(0xFF161719),
    primaryContainer = Color(0xFF393C41), onPrimaryContainer = Color(0xFFF4F5F6),
    primaryFixed = Color(0xFFE2E5E8), onPrimaryFixed = Color(0xFF161719),
    tertiary = Color(0xFFFFBF70), error = Color(0xFFFF918A),
)

internal fun rideInstrumentColors(dark: Boolean) = if (dark) NightRideColors else DayRideColors

internal fun temperatureAlertLevel(temperature: Double?, thresholds: GaugeThresholds?): RideAlertLevel = when {
    temperature == null || !temperature.isFinite() || thresholds == null -> RideAlertLevel.Normal
    temperature >= thresholds.upper -> RideAlertLevel.Critical
    temperature >= thresholds.warning -> RideAlertLevel.Warning
    else -> RideAlertLevel.Normal
}

private fun pulseTargetAccent(colors: ColorScheme) =
    if (colors.background == Color.Black) Color(0xFF7DE7C4) else Color(0xFF006851)

private data class RideScaleBands(
    val current: Color,
    val target: ClosedFloatingPointRange<Float>? = null,
    val warningFrom: Float? = null,
    val alertFrom: Float? = null,
) {
    fun tickColor(position: Float, colors: ColorScheme): Color = when {
        alertFrom?.let { position >= it } == true -> colors.error
        warningFrom?.let { position >= it } == true -> colors.tertiary
        target?.contains(position) == true -> pulseTargetAccent(colors)
        else -> colors.onSurface
    }
}

private fun rideTickColor(
    position: Float,
    fill: Float?,
    isMarker: Boolean,
    bands: RideScaleBands?,
    colors: ColorScheme,
): Color {
    if (isMarker && bands != null) return bands.current
    val tint = bands?.tickColor(position, colors) ?: colors.onSurface
    if (fill != null && position <= fill) return tint
    return lerp(colors.background, tint, if (tint == colors.onSurface) .45f else .67f)
}

@Composable
internal fun BikeRideDashboard(
    model: DashboardModel,
    modifier: Modifier,
    showBikeReadings: Boolean,
    connect: () -> Unit,
    startWorkout: () -> Unit,
) {
    val workouts = model.displayWorkouts
    val active = workouts.active
    val paused = active?.pausedSinceMs != null
    var confirmCancel by rememberSaveable(active?.id) { mutableStateOf(false) }
    LaunchedEffect(model.demo, showBikeReadings) {
        if (showBikeReadings && !model.demo) model.readDashboardAssistMode()
    }
    var progress by remember(active?.id, paused) { mutableStateOf(workouts.snapshot()) }
    LaunchedEffect(active?.id, paused) {
        while (active != null && !paused) {
            progress = workouts.snapshot()
            delay(1_000L)
        }
    }
    val view = LocalView.current
    val keepScreenOn = showBikeReadings && model.keepRideScreenOn && !paused
    DisposableEffect(view, keepScreenOn) {
        val original = view.keepScreenOn
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = original }
    }

    val colors = MaterialTheme.colorScheme
    val sample = model.displayTelemetry.takeIf { showBikeReadings }
    val speed = sample?.speedKmh?.takeIf(Double::isFinite)?.let(::abs)
    val pulse = model.displayPulse.takeIf { showBikeReadings }
    val riderWatts = model.displayPedaling?.sample?.watts?.takeIf { showBikeReadings && !paused }
    val charge = sample?.batteryPercent?.takeIf(Double::isFinite)
    val chargeFill = charge?.div(100)?.toFloat()?.coerceIn(0f, 1f)
    val distanceKm = (if (active != null) workouts.distanceMeters else model.displayTripMeters.takeIf { showBikeReadings })?.div(1000)
    val range = active?.pulseTarget ?: model.displayPulseRange
    val pulseAxis = pulseAxis(range)
    val focus = model.rideFocus.withPulseAvailable(pulse != null)
    val scaleMetric = model.rideScaleSource.resolve(model.rideFocus, pulse != null)
    val chargeFormat = instrumentValue(t(R.string.bike_charge_short), charge, "%")
    val speedFormat = instrumentValue(t(R.string.speed), speed, t(R.string.unit_km_h))
    val motorFormat = instrumentValue(t(R.string.ride_panel_motor), sample?.motorC, "°C")
    val motorAxis = GaugeMetric.Motor.axis
    val motorFill = sample?.motorC?.takeIf(Double::isFinite)?.let { zonePosition(it, motorAxis) }
    val motorThresholds = model.gaugeZones[GaugeMetric.Motor]
    val estimatedKm = model.displayRangeMetres?.div(1000)?.takeIf { showBikeReadings && it.isFinite() }
    val rangeFormat = estimatedKm?.let {
        dashboardValue(t(R.string.estimated_range), it, t(R.string.unit_km), approximate = true)
    } ?: DashboardValue(t(R.string.estimated_range), "—")
    val pulseFormat = instrumentValue(t(R.string.heart_rate), pulse?.toDouble(), t(R.string.unit_bpm))
    val powerFormat = riderWatts?.let { dashboardValue(t(R.string.workout_power_label), it, t(R.string.unit_w), approximate = true) }
        ?: instrumentValue(t(R.string.workout_power_label), null, t(R.string.unit_w))
    val distanceFormat = instrumentValue(t(R.string.workout_live_distance), distanceKm, t(R.string.unit_km), decimals = 2)
    val reading = when (focus) {
        RideFocus.Speed -> speedFormat
        RideFocus.Pulse -> pulseFormat
        RideFocus.Power -> powerFormat
        RideFocus.Distance -> distanceFormat
        RideFocus.Motor -> motorFormat.copy(label = t(R.string.motor_temperature))
    }
    val speedFill = displayedNumber(speed, t(R.string.unit_km_h))?.let { zonePosition(it, 0..displayedSpeedScale()) }
    val pulseFill = pulse?.let { zonePosition(it.toDouble(), pulseAxis) }
    val powerFill = riderWatts?.let { zonePosition(it, 0..500) }
    val scaleFill = when (scaleMetric) {
        RideFocus.Speed -> speedFill
        RideFocus.Pulse -> pulseFill
        RideFocus.Power -> powerFill
        RideFocus.Motor -> motorFill
        RideFocus.Distance, null -> null
    }
    val fault = sample?.faultCode?.takeIf { it != 0 }
    val hot = listOf(GaugeMetric.Motor, GaugeMetric.Controller)
        .map { metric -> metric to temperatureAlertLevel(metric.value(sample), model.gaugeZones[metric]) }
        .maxBy { it.second }
    val (hotMetric, heatLevel) = hot
    val notice = when {
        fault != null -> t(R.string.diagnostics_fault, t(R.string.code, fault))
        hotMetric == GaugeMetric.Controller && heatLevel == RideAlertLevel.Critical -> t(R.string.ride_panel_controller_overheating)
        hotMetric == GaugeMetric.Controller && heatLevel == RideAlertLevel.Warning -> t(R.string.ride_panel_controller_hot)
        else -> null
    }
    val noticeColor = if (fault != null || heatLevel == RideAlertLevel.Critical) colors.error else colors.tertiary
    val assistMode = model.dashboardAssistMode
    val rocketGlow = animateFloatAsState(
        if (assistMode == RideMode.Turbo && fault == null && heatLevel == RideAlertLevel.Normal) 1f else 0f,
        label = "Rocket dial glow",
    )
    val motorAlert = temperatureAlertLevel(sample?.motorC, motorThresholds)
    val motorColor = when (motorAlert) {
        RideAlertLevel.Normal -> colors.onSurface
        RideAlertLevel.Warning -> colors.tertiary
        RideAlertLevel.Critical -> colors.error
    }
    val motorAlertLabel = when (motorAlert) {
        RideAlertLevel.Normal -> null
        RideAlertLevel.Warning -> t(R.string.ride_panel_motor_hot)
        RideAlertLevel.Critical -> t(R.string.ride_panel_motor_overheating)
    }
    val motorBands = motorThresholds?.let {
        RideScaleBands(motorColor, warningFrom = zonePosition(it.warning.toDouble(), motorAxis),
            alertFrom = zonePosition(it.upper.toDouble(), motorAxis))
    }
    val nightWarning = colors.background == Color.Black && notice != null
    val warningGlow = if (nightWarning) Modifier.drawWithCache {
        val radius = size.width * .40f
        val glowCenter = Offset(size.width / 2f, size.height / 2f)
        val intensity = if (noticeColor == colors.error) .19f else .08f
        val glow = Brush.radialGradient(listOf(noticeColor.copy(alpha = intensity), Color.Transparent),
            center = glowCenter, radius = radius)
        onDrawBehind { scale(1f, .23f, pivot = glowCenter) { drawCircle(glow, radius = radius) } }
    } else Modifier
    val pulseZone = pulse?.let { range?.zone(it) }
    val target = range?.let { zonePosition(it.low.toDouble(), pulseAxis)..zonePosition(it.high.toDouble(), pulseAxis) }
    val pulseZoneColor = when (pulseZone) {
        HeartRateZone.InRange -> pulseTargetAccent(colors)
        HeartRateZone.Above -> colors.tertiary
        HeartRateZone.Warning -> colors.error
        else -> colors.onSurface
    }
    val pulseBands = range?.let {
        RideScaleBands(pulseZoneColor, target, zonePosition(it.high.toDouble(), pulseAxis),
            it.alert?.let { alert -> zonePosition(alert.toDouble(), pulseAxis) })
    }
    val scaleBands = when (scaleMetric) {
        RideFocus.Pulse -> pulseBands
        RideFocus.Motor -> motorBands
        else -> null
    }
    val readingColor = when (focus) {
        RideFocus.Motor -> motorColor
        RideFocus.Pulse -> when (pulseZone) {
            HeartRateZone.Above, HeartRateZone.Warning -> pulseZoneColor
            else -> colors.onSurface
        }
        else -> colors.onSurface
    }
    val scaleCaption = when {
        scaleMetric != null && scaleMetric != focus -> t(R.string.ride_scale_caption, t(scaleMetric.titleRes))
        focus == RideFocus.Pulse && range != null -> "${range.low}–${range.high} ${t(R.string.unit_bpm)}"
        else -> null
    }
    val scaleCaptionColor = when {
        scaleMetric == RideFocus.Pulse -> pulseZoneColor
        scaleMetric == RideFocus.Motor -> motorColor
        scaleMetric == null && focus == RideFocus.Pulse -> pulseZoneColor
        else -> colors.onSurfaceVariant
    }
    val profileStatus = model.profileStatus
    val voiceCaption = model.rideVoiceCaption?.takeUnless {
        it == RideVoiceCue.MotorHeating || it == RideVoiceCue.MotorOverheating
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val scroll = maxHeight < 520.dp || LocalDensity.current.fontScale > 1.25f
        val preferredDiameter = minOf((maxWidth - 40.dp).coerceAtLeast(1.dp), maxHeight * .38f, 265.dp)
        Column(Modifier.fillMaxSize().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 22.dp, vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (showBikeReadings && focus != RideFocus.Speed) {
                RideHudMetric(speedFormat, Modifier.fillMaxWidth(.5f).align(Alignment.Start))
            }

            val captionHeight = if (scaleCaption == null) 0.dp else 30.dp
            val main = if (scroll) {
                Modifier.height(preferredDiameter + (if (showBikeReadings) rideAssistControlHeight + captionHeight else 52.dp))
            } else Modifier.weight(1f)
            if (showBikeReadings) {
                BoxWithConstraints(main.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val diameter = minOf(preferredDiameter, (maxHeight - rideAssistControlHeight - captionHeight).coerceAtLeast(1.dp))
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(diameter).drawWithCache {
                            val tint = rideAssistAccent(RideMode.Turbo, colors.background == Color.Black)
                            val strength = if (colors.background == Color.Black) .36f else .16f
                            val radius = size.minDimension * .52f
                            val center = Offset(size.width / 2f, size.height * .52f)
                            val glow = Brush.radialGradient(
                                0f to tint.copy(alpha = strength),
                                .52f to tint.copy(alpha = strength * .57f),
                                1f to Color.Transparent,
                                center = center,
                                radius = radius,
                            )
                            onDrawBehind {
                                val alpha = rocketGlow.value
                                if (alpha > 0) scale(1f, .72f, pivot = center) {
                                    drawCircle(glow, radius, center, alpha = alpha)
                                }
                            }
                        }, contentAlignment = Alignment.Center) {
                            if (scaleMetric != null && !model.rideLinearScale) {
                                RideArcScale(scaleFill, Modifier.fillMaxSize(), scaleBands)
                            }
                            val linear = scaleMetric != null && model.rideLinearScale
                            val primaryState = if (focus == RideFocus.Pulse) pulseZone?.label else null
                            Column(Modifier.padding(bottom = if (linear) 24.dp else 0.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (focus == RideFocus.Pulse) Icon(PhosphorIcons.Regular.Heart, null, Modifier.size(17.dp))
                                    if (focus == RideFocus.Motor && motorAlertLabel != null) {
                                        Icon(PhosphorIcons.Regular.WarningCircle, motorAlertLabel, Modifier.size(18.dp), tint = motorColor)
                                    }
                                    Text(reading.label, style = MaterialTheme.typography.bodyLarge)
                                }
                                val digits = with(LocalDensity.current) {
                                    (diameter * minOf(.36f, 1.45f / reading.value.length)).toSp()
                                }
                                Text(reading.value, Modifier.semantics { primaryState?.let { stateDescription = it } },
                                    maxLines = 1, style = MaterialTheme.typography.displayLarge.copy(
                                    fontSize = digits, lineHeight = digits, fontWeight = FontWeight.Normal, letterSpacing = (-3).sp,
                                    color = readingColor,
                                ).withTabularDigits())
                                Text(reading.unit.orEmpty(), style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
                                if (focus != RideFocus.Motor && motorFill != null) {
                                    val miniArc = motorFill.takeIf { scaleMetric != null && scaleMetric != RideFocus.Motor && diameter >= 200.dp }
                                    RideMotorReading(motorFormat, motorColor, motorAlertLabel, miniArc)
                                }
                            }
                            if (linear) {
                                RideLinearScale(scaleFill, Modifier.align(Alignment.BottomCenter).fillMaxWidth(.82f).padding(bottom = 14.dp),
                                    bands = scaleBands)
                            }
                        }
                        if (scaleCaption != null) {
                            Box(Modifier.heightIn(min = captionHeight), contentAlignment = Alignment.Center) {
                                Text(scaleCaption, color = scaleCaptionColor, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        RideAssistSelector(assistMode, model.canSelectDashboardAssist, model.rideDark, model::applyRideMode)
                    }
                }
                val showPulse = pulse != null && focus != RideFocus.Pulse
                val showPower = riderWatts != null && focus != RideFocus.Power
                if (showPulse || showPower) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 96.dp), horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.Top) {
                        if (showPulse) RideHudMetric(pulseFormat, Modifier.weight(1f), pulseFill,
                            ticks = 24.takeUnless { scaleMetric == RideFocus.Pulse }, bands = pulseBands,
                            numberColor = if (pulseZone == HeartRateZone.Warning || pulseZone == HeartRateZone.Above) pulseZoneColor
                                else Color.Unspecified, readingState = pulseZone?.label)
                        if (showPower) RideHudMetric(powerFormat, Modifier.weight(1f), powerFill,
                            ticks = 24.takeUnless { scaleMetric == RideFocus.Power })
                    }
                }
            } else {
                Column(main.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(PhosphorIcons.Regular.Bluetooth, null, Modifier.size(28.dp))
                    val connecting = model.connection.state == LinkState.Connecting || model.connection.state == LinkState.Reading
                    Text(t(if (connecting) R.string.connecting else R.string.ride_waiting_for_bike),
                        Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyLarge)
                    if (!connecting) TextButton(onClick = connect) { Text(t(R.string.ride_connect_bike)) }
                }
            }

            if (showBikeReadings || active != null) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val showDistance = (focus != RideFocus.Distance || !showBikeReadings) && (active != null || distanceKm != null)
                    if (active != null || showDistance) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            if (active != null) {
                                val elapsed = progress?.durationMs?.let { DateUtils.formatElapsedTime(it / 1000) } ?: "—"
                                RideHudMetric(DashboardValue(t(R.string.recording_time), elapsed), Modifier.weight(1f), showLabel = false)
                            }
                            if (showDistance) {
                                RideHudMetric(distanceFormat, Modifier.weight(1f), showLabel = active == null || distanceKm == null)
                            }
                        }
                    }
                    if (showBikeReadings) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                RideHudMetric(chargeFormat, Modifier.weight(1f))
                                RideHudMetric(rangeFormat, Modifier.weight(1f))
                            }
                            Box(Modifier.fillMaxWidth().height(4.dp)) {
                                if (chargeFill != null) {
                                    LinearProgressIndicator(
                                        progress = { chargeFill },
                                        modifier = Modifier.fillMaxSize(),
                                        color = colors.onSurface,
                                        trackColor = colors.onSurface.copy(alpha = .18f),
                                        strokeCap = StrokeCap.Round,
                                        gapSize = 0.dp,
                                        drawStopIndicator = {},
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 32.dp).then(warningGlow), contentAlignment = Alignment.Center) {
                if (notice != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Icon(PhosphorIcons.Regular.WarningCircle, null, Modifier.size(20.dp), tint = noticeColor)
                        Text(notice, color = noticeColor, style = MaterialTheme.typography.bodyMedium)
                        if (fault == null) {
                            hotMetric.value(sample)?.let { degrees ->
                                Text("${format(degrees, 0)} °C", color = noticeColor, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                } else if (showBikeReadings && profileStatus !in setOf(ProfileStatus.Offline, ProfileStatus.Ready, ProfileStatus.Demo, ProfileStatus.Applied)) {
                    RideProfileIndicator(profileStatus)
                } else if (voiceCaption != null) {
                    Text(voiceCaption.caption(), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                } else if (showBikeReadings && assistMode == null) {
                    Text(t(R.string.ride_assist_unknown), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            if (active != null) {
                val pauseOrResume = if (paused) R.string.workout_resume to model::resumeWorkout
                    else R.string.workout_pause to model::pauseWorkout
                val actions = listOf(
                    pauseOrResume,
                    R.string.workout_finish_short to model::finishWorkout,
                    R.string.workout_cancel_short to { confirmCancel = true },
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    actions.forEach { (label, action) ->
                        TextButton(onClick = action, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                            Text(t(label), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                                color = if (label == R.string.workout_cancel_short) colors.error else colors.onSurface)
                        }
                    }
                }
            } else if (showBikeReadings && model.canStartWorkout) {
                TextButton(onClick = startWorkout) {
                    Text(t(R.string.bike_start_workout))
                }
            }
        }
    }
    if (active != null && confirmCancel) {
        WorkoutDiscardDialog(
            dismiss = { confirmCancel = false },
            discard = { confirmCancel = false; model.cancelWorkout() },
        )
    }
}

@Composable
private fun RideAssistSelector(selected: RideMode?, enabled: Boolean, dark: Boolean, choose: (RideMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val stripColor = animateColorAsState(
        selected?.let { rideAssistAccent(it, dark).copy(alpha = if (dark) .27f else .20f) } ?: Color.Transparent,
        animationSpec = tween(320), label = "Assist strip tint",
    )
    BoxWithConstraints(Modifier.fillMaxWidth().drawWithCache {
        val tint = stripColor.value
        val radius = (size.width / 2f).coerceAtLeast(1f)
        val center = Offset(size.width / 2f, size.height / 2f)
        val brush = Brush.radialGradient(
            0f to tint, .52f to tint.copy(alpha = tint.alpha * .62f), 1f to Color.Transparent,
            center = center, radius = radius,
        )
        onDrawBehind {
            if (tint.alpha > 0f && size.height > 0f) {
                scale(1f, size.height / (2f * radius), pivot = center) {
                    drawCircle(brush, radius, center)
                }
            }
        }
    }) {
        val width = maxWidth / RideMode.entries.size
        val selectionOffset by animateDpAsState(width * (selected?.ordinal ?: 0), label = "Assist selection")
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            RideMode.entries.forEach { mode ->
                val active = mode == selected
                val accent = rideAssistAccent(mode, dark)
                Box(
                    Modifier.weight(1f).heightIn(min = rideAssistControlHeight)
                        .selectable(selected = active, enabled = enabled, role = Role.RadioButton, onClick = { choose(mode) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(mode.label, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelLarge,
                        color = if (active) accent else lerp(accent, colors.onSurfaceVariant, .7f))
                }
            }
        }
        if (selected != null) {
            Box(Modifier.align(Alignment.BottomStart).offset(x = selectionOffset).width(width)
                .padding(start = 16.dp, end = 16.dp, bottom = 3.dp).height(2.dp)
                .background(rideAssistAccent(selected, dark), CircleShape))
        }
    }
}

private fun rideAssistAccent(mode: RideMode, dark: Boolean) = when (mode) {
    RideMode.Eco -> if (dark) Color(0xFF76E1AE) else Color(0xFF18613C)
    RideMode.Trail -> if (dark) Color(0xFFA3CAFA) else Color(0xFF285D94)
    RideMode.Turbo -> if (dark) Color(0xFFFF848B) else Color(0xFFAF2537)
}

@Composable
private fun RideMotorReading(reading: DashboardValue, color: Color, alert: String?, fill: Float?) {
    val colors = MaterialTheme.colorScheme
    val title = t(R.string.motor_temperature)
    Column(
        Modifier.padding(top = 8.dp).clearAndSetSemantics {
            contentDescription = listOfNotNull(title, reading.value, reading.unit).joinToString(" ")
            if (alert != null) stateDescription = alert
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(if (alert == null) PhosphorIcons.Regular.ThermometerSimple else PhosphorIcons.Regular.WarningCircle,
                null, Modifier.size(17.dp), tint = color)
            DashboardNumber(reading.value, reading.unit, MaterialTheme.typography.titleMedium.copy(color = color))
        }
        if (fill != null) Canvas(Modifier.width(72.dp).height(11.dp)) {
            val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            val oval = Size((size.width - stroke.width) * 1.414f, size.height * 3.8f)
            val topLeft = Offset((size.width - oval.width) / 2f, size.height - stroke.width / 2f - oval.height)
            drawArc(colors.outlineVariant, 135f, -90f, useCenter = false, topLeft = topLeft, size = oval, style = stroke)
            if (fill > 0) drawArc(color, 135f, -90f * fill, useCenter = false, topLeft = topLeft, size = oval, style = stroke)
        }
    }
}

@Composable
private fun RideHudMetric(
    value: DashboardValue,
    modifier: Modifier,
    fill: Float? = null,
    ticks: Int? = null,
    bands: RideScaleBands? = null,
    numberColor: Color = Color.Unspecified,
    readingState: String? = null,
    showLabel: Boolean = true,
) {
    val type = MaterialTheme.typography
    val accessibility = when {
        !showLabel -> Modifier.clearAndSetSemantics {
            contentDescription = listOfNotNull(value.label, value.value, value.unit).joinToString(" ")
        }
        readingState != null -> Modifier.semantics(mergeDescendants = true) { stateDescription = readingState }
        else -> Modifier
    }
    Column(modifier.then(accessibility), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        DashboardNumber(value.value, value.unit,
            type.headlineSmall.copy(fontWeight = FontWeight.Medium, color = numberColor))
        if (showLabel) Text(value.label, style = type.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ticks != null) {
            RideLinearScale(fill, Modifier.fillMaxWidth(.72f).padding(top = 4.dp),
                ticks = ticks, bands = bands, short = true)
        }
    }
}

@Composable
private fun RideArcScale(fill: Float?, modifier: Modifier, bands: RideScaleBands?) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.padding(8.dp)) {
        val ticks = 44
        val step = 244f / ticks
        val marker = fill?.takeIf { bands != null }?.let { (it * ticks).toInt().coerceIn(0, ticks - 1) }
        for (index in 0 until ticks) {
            val position = (index + .5f) / ticks
            val color = rideTickColor(position, fill, index == marker, bands, colors)
            val width = when {
                index == marker -> 17.dp
                bands?.target?.contains(position) == true -> 12.dp
                else -> 8.dp
            }
            drawArc(color, 148f + index * step, 2.8f, useCenter = false, style = Stroke(width.toPx()))
        }
    }
}

@Composable
private fun RideLinearScale(
    fill: Float?,
    modifier: Modifier,
    ticks: Int = 30,
    bands: RideScaleBands? = null,
    short: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.height(if (short) 10.dp else 16.dp)) {
        val spacing = size.width / ticks
        val marker = fill?.takeIf { bands != null }?.let { (it * ticks).toInt().coerceIn(0, ticks - 1) }
        for (index in 0 until ticks) {
            val position = (index + .5f) / ticks
            val height = when {
                index == marker -> size.height
                bands?.target?.contains(position) == true -> size.height * .80f
                else -> size.height * .52f
            }
            val x = position * size.width
            val color = rideTickColor(position, fill, index == marker, bands, colors)
            drawLine(color, Offset(x, center.y - height / 2), Offset(x, center.y + height / 2), strokeWidth = spacing * .68f)
        }
    }
}

private fun instrumentValue(label: String, value: Double?, unit: String, decimals: Int = 0): DashboardValue =
    value?.takeIf(Double::isFinite)?.let { dashboardValue(label, it, unit, decimals) } ?: DashboardValue(label, "—")

@Composable
internal fun RidePanelValue(
    value: DashboardValue,
    modifier: Modifier,
    style: TextStyle,
    icon: ImageVector? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            icon?.let { Icon(it, null, Modifier.size(18.dp), tint = accent) }
            Text(value.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.alpha(if (value.value == "—") .45f else 1f)) {
            DashboardNumber(value.value, value.unit, style, unitStyle = MaterialTheme.typography.bodyMedium)
        }
    }
}

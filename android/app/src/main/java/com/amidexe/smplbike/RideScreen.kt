package com.amidexe.smplbike

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.BluetoothSlash
import com.adamglin.phosphoricons.regular.CheckCircle
import com.adamglin.phosphoricons.regular.RoadHorizon
import com.adamglin.phosphoricons.regular.WarningCircle

@Composable
internal fun RideScreen(
    model: DashboardModel,
    modifier: Modifier,
    showSettings: () -> Unit,
    openPulse: () -> Unit,
    initialTab: Int,
    onTab: (Int) -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(view, model.keepRideScreenOn) {
        val original = view.keepScreenOn
        view.keepScreenOn = model.keepRideScreenOn
        onDispose { view.keepScreenOn = original }
    }
    val sample = model.displayTelemetry
    val summary = model.displayRide
    val pager = rememberPagerState(initialPage = initialTab) { RideDashboardTab.entries.size }
    var selectedWorkoutId by rememberSaveable(model.demo) { mutableStateOf<String?>(null) }
    val workoutListState = rememberLazyListState()
    LaunchedEffect(pager.currentPage) { onTab(pager.currentPage) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(Brush.verticalGradient(
        0f to colors.surface, 0.46f to colors.background, 1f to colors.background,
    ))) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            pageSpacing = 12.dp,
            verticalAlignment = Alignment.Top,
        ) { index ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
                val tab = RideDashboardTab.entries[index]
                val horizontal = tab != RideDashboardTab.Ride && maxWidth >= 450.dp && maxHeight < 360.dp
                if (tab == RideDashboardTab.Pulse) {
                    val workout = model.displayWorkouts.history.firstOrNull { it.id == selectedWorkoutId }
                    if (workout != null) {
                        BackHandler(index == pager.currentPage) { selectedWorkoutId = null }
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { selectedWorkoutId = null }) {
                                    Icon(PhosphorIcons.Regular.ArrowLeft, t(R.string.back))
                                }
                                Text(t(R.string.workout_title), style = MaterialTheme.typography.titleMedium)
                            }
                            StoredWorkoutDetail(model.displayWorkouts, workout.id, Modifier.weight(1f))
                        }
                        return@BoxWithConstraints
                    }
                    WorkoutScreen(model, Modifier, workoutListState,
                        openActiveWorkout = { scope.launch { pager.animateScrollToPage(RideDashboardTab.Ride.ordinal) } },
                    ) { selectedWorkoutId = it }
                    return@BoxWithConstraints
                }
                val showRideOverview = tab == RideDashboardTab.Ride && !horizontal && maxHeight >= 415.dp
                val showMotorOverview = tab == RideDashboardTab.Motor && !horizontal && maxHeight >= 366.dp
                val heroHeight = (maxHeight * 0.29f).coerceIn(100.dp, 150.dp)
                val driveHeight = 68.dp
                val cards = model.rideCardOrder.filter {
                    it.tab == tab && (it != RideDashboardCard.Workout || model.displayWorkouts.active != null)
                }
                val workoutId = "ride:${RideDashboardCard.Workout.name}"
                val workoutExpanded = model.isCardExpanded(workoutId)
                val workoutHeight = if (RideDashboardCard.Workout !in cards) 0.dp
                    else if (workoutExpanded) WORKOUT_CARD_HEIGHT else 56.dp
                val instrumentCount = cards.count {
                    !(it == RideDashboardCard.Speed && showRideOverview) &&
                        it != RideDashboardCard.Workout
                }
                val verticalSpace = maxHeight - (if (showMotorOverview) heroHeight + 8.dp else 0.dp) -
                    (if (showRideOverview) heroHeight + driveHeight + 8.dp else 0.dp) - workoutHeight
                val cardHeight = if (horizontal || cards.size == 1) verticalSpace.coerceIn(0.dp, 164.dp)
                    else ((verticalSpace - 8.dp * (cards.size - 1)) / instrumentCount.coerceAtLeast(1)).coerceIn(0.dp, 140.dp)
                val scroll = if (tab == RideDashboardTab.Ride) Modifier.verticalScroll(rememberScrollState()) else Modifier
                val showMotor = { scope.launch { pager.animateScrollToPage(RideDashboardTab.Motor.ordinal) }; Unit }
                val positions = remember(tab, horizontal) { mutableStateMapOf<RideDashboardCard, Offset>() }
                var dragging by remember(tab) { mutableStateOf<RideDashboardCard?>(null) }
                var distanceDragged by remember(tab) { mutableStateOf(Offset.Zero) }
                fun axis(offset: Offset) = if (horizontal) offset.x else offset.y
                val haptics = LocalHapticFeedback.current
                Column(scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showMotorOverview) {
                        MotorOverview(model, sample, heroHeight)
                    }
                    RideWidgetLayout(horizontal, cards.size) { i ->
                        val card = cards[i]
                        key(card) {
                            val reorder = if (cards.size < 2) Modifier else Modifier.pointerInput(card, cards, horizontal) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        dragging = card
                                        distanceDragged = Offset.Zero
                                    },
                                    onDragCancel = { dragging = null; distanceDragged = Offset.Zero },
                                    onDragEnd = {
                                        val source = positions[card]
                                        if (source != null) {
                                            val targetAxis = axis(source + distanceDragged)
                                            val target = cards.withIndex().minByOrNull { (_, item) ->
                                                abs(axis(positions[item] ?: source) - targetAxis)
                                            }
                                            if (target != null) model.reorderRideCard(card, target.index - i)
                                        }
                                        dragging = null
                                        distanceDragged = Offset.Zero
                                    },
                                ) { change, amount ->
                                    change.consume()
                                    distanceDragged += amount
                                }
                            }
                            Box(
                                Modifier.fillMaxWidth().then(reorder)
                                    .onGloballyPositioned { positions[card] = it.boundsInRoot().center }
                                    .zIndex(if (dragging == card) 1f else 0f),
                            ) {
                                Box(Modifier.graphicsLayer {
                                    if (dragging == card) {
                                        if (horizontal) translationX = distanceDragged.x else translationY = distanceDragged.y
                                    }
                                }) {
                                    if (card == RideDashboardCard.Speed && showRideOverview) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            RideOverview(sample, model.displayPulse, model.displayPulseRange, heroHeight, openPulse)
                                            DriveStrip(model, sample, driveHeight, showMotor)
                                        }
                                    } else if (card == RideDashboardCard.Workout) {
                                        RideWorkoutControl(model, RideCardStyle(WORKOUT_CARD_HEIGHT, workoutExpanded,
                                            false, false) { model.toggleCard(workoutId) })
                                    } else {
                                        val id = "ride:${card.name}"
                                        val expanded = model.isCardExpanded(id)
                                        val toggle = { model.toggleCard(id) }
                                        val height = if (tab == RideDashboardTab.Ride) cardHeight.coerceAtLeast(88.dp) else cardHeight
                                        val style = RideCardStyle(height, expanded, horizontal && cards.size > 1, showMotorOverview, toggle)
                                        RideDashboardInstrument(card, model, sample, summary, style)
                                    }

                                }
                            }
                        }
                    }
                }
            }
        }
        RideChoices(
            labels = RideDashboardTab.entries.map { it.title } + t(R.string.settings),
            selection = pager.currentPage,
            choose = { index ->
                if (index == RideDashboardTab.entries.size) showSettings()
                else scope.launch { pager.animateScrollToPage(index) }
            },
            role = Role.Tab,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

internal data class RideCardStyle(
    val height: Dp,
    val expanded: Boolean,
    val narrow: Boolean,
    val readingInOverview: Boolean,
    val toggle: () -> Unit,
) {
    val compact: Boolean get() = narrow || height < 140.dp
}

@Composable
internal fun RideInstrumentCard(
    title: String,
    glance: String,
    style: RideCardStyle,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().height(if (style.expanded) style.height else 56.dp),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxSize().background(Brush.linearGradient(
                listOf(colors.surfaceContainerHigh, colors.surfaceContainerLow),
            )).padding(horizontal = 14.dp, vertical = 3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WidgetDisclosure(
                    title, style.expanded, style.toggle, glance, Modifier.weight(1f),
                    minHeight = if (style.height < 108.dp && style.expanded) 36.dp else 48.dp,
                )
                action?.invoke()
            }
            if (style.expanded) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.CenterStart) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) { content() }
                }
            }
        }
    }
}

@Composable
private fun RideDashboardInstrument(
    card: RideDashboardCard,
    model: DashboardModel,
    sample: Telemetry?,
    summary: RideSummary,
    style: RideCardStyle,
) {
    val trip = distance(model.displayTripMeters)
    val odometer = distance(model.displayOdometerMeters?.toDouble())
    val measurement = card.gauge?.let { value(it.value(sample), it.unit, 0) }.orEmpty()
    val speedKmh = sample?.speedKmh?.let(::abs)
    val speedUnit = t(R.string.unit_km_h)
    val speed = value(speedKmh, speedUnit)
    val glance = when (card) {
        RideDashboardCard.Speed -> speed
        RideDashboardCard.Trip -> odometer
        RideDashboardCard.Profiles -> model.rideMode?.label ?: "—"
        else -> measurement
    }
    val history = model.displayDriveHistory
    val peakTemperature = when (card.gauge) {
        GaugeMetric.Motor -> summary.peakMotorC
        GaugeMetric.Controller -> summary.peakControllerC
        else -> null
    }
    val caption = when {
        card.gauge == GaugeMetric.Power && style.readingInOverview && style.expanded && history.size > 1 -> R.string.power_period
        else -> null
    }
    val headerCaption = peakTemperature?.let {
        val tripMax = t(R.string.temperature_trip_max, value(it, "°C", 0))
        if (style.readingInOverview && style.expanded && history.size > 1) {
            "${t(R.string.temperature_period)} · $tripMax"
        } else tripMax
    } ?: caption?.let { t(it) }
    val headerAction: (@Composable () -> Unit)? = when {
        card == RideDashboardCard.Profiles -> {
            val status = when {
                model.profileStatus == ProfileStatus.Applied && model.rideMode != model.verifiedMode -> ProfileStatus.Ready
                model.profileStatus == ProfileStatus.Offline &&
                    (model.rideMode == null || model.connection.state == LinkState.Live) -> ProfileStatus.Ready
                else -> model.profileStatus
            }
            { RideProfileIndicator(status) }
        }
        headerCaption != null -> {
            {
                Text(headerCaption, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        else -> null
    }
    RideInstrumentCard(
        if (card == RideDashboardCard.Profiles) t(R.string.profile_selected) else card.title,
        glance, style, action = headerAction,
    ) {
        when (card) {
            RideDashboardCard.Speed -> Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (style.height < 123.dp) {
                    RideReading(speed, style.compact)
                    RideDetail(t(R.string.battery_2), value(sample?.batteryPercent, "%", 0))
                } else {
                    val speedScale = displayedSpeedScale()
                    val uiSpeed = displayedNumber(speedKmh, speedUnit)
                    val unit = displayedUnit(speedUnit)
                    RideDial(
                        uiSpeed?.let { zonePosition(it, 0..speedScale) },
                        MaterialTheme.colorScheme.primary,
                        diameter = if (style.narrow) 55.dp else if (style.height < 155.dp) 66.dp else 100.dp,
                        description = t(R.string.speed_scale_accessibility, speedScale, unit),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (style.narrow) Text(format(uiSpeed), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            else RideReading(format(uiSpeed), compact = style.height < 155.dp)
                            Text(unit, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (!style.narrow && style.height >= 155.dp) {
                        Text(t(R.string.speed_scale, speedScale, unit), Modifier.weight(1f).padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    BatteryDial(sample?.batteryPercent, small = style.narrow, compact = style.height < 155.dp)
                }
            }
            RideDashboardCard.Trip -> if (style.narrow) {
                RideStatistic(t(R.string.total_odometer), odometer)
                RideStatistic(t(R.string.trip_distance_short), trip)
                RideStatistic(t(R.string.estimated_range), distance(model.displayRangeMetres, 1))
                RideStatistic(t(R.string.average_consumption), value(VescRideMetrics.from(sample).whPerKm, t(R.string.unit_wh_km)))
            } else {
                val metrics = VescRideMetrics.from(sample)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RideDetail(t(R.string.total_odometer), odometer, Modifier.weight(1.25f))
                    RideDetail(t(R.string.trip_distance_short), trip, Modifier.weight(1f))
                    RideDetail(t(R.string.estimated_range), distance(model.displayRangeMetres, 1), Modifier.weight(1f))
                }
                if (style.height >= 124.dp) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RideDetail(t(R.string.average_consumption), value(metrics.whPerKm, t(R.string.unit_wh_km)), Modifier.weight(1.25f))
                    RideDetail(t(R.string.trip_energy_used), value(summary.consumedWh, t(R.string.unit_wh), 0), Modifier.weight(1f))
                    RideDetail(t(R.string.battery_power), value(GaugeMetric.Power.value(sample), t(R.string.unit_w), 0), Modifier.weight(1.25f))
                }
            }
            RideDashboardCard.Profiles -> RideModeChoices(model.rideMode, model::applyRideMode, compact = style.narrow || style.height < 108.dp)
            else -> card.gauge?.let { metric ->
                val reading = metric.value(sample)
                val thresholds = model.gaugeZones[metric]
                if (metric != GaugeMetric.Power || history.size > 1 &&
                    (style.readingInOverview || style.height >= 122.dp) &&
                    (thresholds == null || style.readingInOverview)
                ) {
                    if (!style.readingInOverview) Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RideReading(measurement, style.compact)
                        if (history.size > 1) Text(t(if (metric == GaugeMetric.Power) R.string.power_period else R.string.temperature_period),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (history.size > 1) {
                        DriveTrend(history, metric, gaugeMarkerColor(thresholds, reading))
                    } else if (style.readingInOverview) {
                        Text(t(R.string.waiting_for_trend), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    if (!style.readingInOverview) RideReading(measurement, style.compact)
                    GaugeScale(metric, thresholds, reading, showLabels = style.readingInOverview || style.height >= 133.dp)
                }
            }
        }
    }
}

@Composable
private fun RideWidgetLayout(horizontal: Boolean, count: Int, widget: @Composable (Int) -> Unit) {
    if (horizontal) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(count) { index -> Box(Modifier.weight(1f)) { widget(index) } }
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(count) { widget(it) }
        }
    }
}

@Composable
internal fun RideReading(reading: String, compact: Boolean, modifier: Modifier = Modifier) {
    Text(
        reading, modifier,
        style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun RideDetail(label: String, reading: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(reading, style = MaterialTheme.typography.labelLarge.copy(lineHeight = 16.sp), maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun RideStatistic(label: String, reading: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(reading, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

internal fun displayedSpeedScale() = if (BuddyPresentation.units == BuddyUnits.US) 40 else 60

@Composable
private fun RideOverview(
    sample: Telemetry?,
    pulse: Int?,
    range: HeartRateRange?,
    height: Dp,
    showPulse: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    InstrumentOverview(height) { diameter ->
        val speedUnit = t(R.string.unit_km_h)
        val speed = displayedNumber(sample?.speedKmh?.let(::abs), speedUnit)
        val scale = displayedSpeedScale()
        OverviewDial(Modifier.weight(1f), t(R.string.speed), format(speed), displayedUnit(speedUnit),
            speed?.let { zonePosition(it, 0..scale) }, colors.primary, diameter,
            t(R.string.speed_scale_accessibility, scale, displayedUnit(speedUnit)))
        OverviewDial(Modifier.weight(1f), t(R.string.battery_2), format(sample?.batteryPercent, 0), "%",
            sample?.batteryPercent?.div(100)?.toFloat()?.coerceIn(0f, 1f), batteryAccent(sample?.batteryPercent), diameter)
        OverviewDial(
            Modifier.weight(1f).clip(CircleShape).clickable(onClick = showPulse),
            t(R.string.heart_rate), format(pulse?.toDouble(), 0), t(R.string.unit_bpm),
            pulse?.let { zonePosition(it.toDouble(), pulseAxis(range)) },
            pulseAccent(pulse, range), diameter,
        )
    }
}

@Composable
private fun InstrumentOverview(height: Dp, content: @Composable RowScope.(Dp) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().height(height),
        color = colors.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        val diameter = (height - 27.dp).coerceAtMost(100.dp)
        Row(
            Modifier.fillMaxSize().background(Brush.verticalGradient(
                listOf(colors.surfaceContainerHigh, colors.surfaceContainerLow),
            )).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content(diameter) }
    }
}

@Composable
private fun MotorOverview(model: DashboardModel, sample: Telemetry?, height: Dp) {
    InstrumentOverview(height) { diameter ->
        for ((metric, label) in driveMetrics) {
            val reading = metric.value(sample)
            OverviewDial(
                Modifier.weight(1f), t(label), format(displayedNumber(reading, metric.unit), 0),
                displayedUnit(metric.unit), reading?.let { zonePosition(it, metric.axis) },
                gaugeMarkerColor(model.gaugeZones[metric], reading), diameter,
            )
        }
    }
}

private val driveMetrics = listOf(
    GaugeMetric.Motor to R.string.motor,
    GaugeMetric.Controller to R.string.controller_short,
    GaugeMetric.Power to R.string.power,
)

@Composable
private fun DriveStrip(model: DashboardModel, sample: Telemetry?, height: Dp, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, modifier = Modifier.fillMaxWidth().height(height),
        shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            for ((metric, label) in driveMetrics.take(2)) {
                val reading = metric.value(sample)
                val thresholds = model.gaugeZones[metric]
                Row(
                    Modifier.fillMaxWidth().height(26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Text(t(label), Modifier.weight(0.8f), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    ReactiveGaugeBar(
                        metric.axis, reading, thresholds?.let { listOf(it.warning, it.upper) }.orEmpty(),
                        gaugeMarkerColor(thresholds, reading), gaugeDescription(metric, reading, thresholds),
                        Modifier.weight(1.7f),
                    )
                    Text(
                        value(reading, metric.unit, 0), Modifier.weight(0.65f),
                        style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End, maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun batteryAccent(percent: Double?): Color {
    val colors = MaterialTheme.colorScheme
    val warning = pulseZoneColor(HeartRateZone.Above)
    return when {
        percent == null -> colors.outlineVariant
        percent <= 45.0 -> lerp(colors.error, warning, zonePosition(percent, 15..45))
        else -> lerp(warning, pulseZoneColor(HeartRateZone.InRange), zonePosition(percent, 45..70))
    }
}

@Composable
internal fun OverviewDial(
    modifier: Modifier,
    title: String,
    reading: String,
    unit: String,
    fraction: Float?,
    color: Color,
    diameter: Dp,
    description: String? = null,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        RideDial(fraction, color, diameter, description) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(reading, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun BatteryDial(percent: Double?, small: Boolean, compact: Boolean) {
    RideDial(
        percent?.div(100)?.toFloat()?.coerceIn(0f, 1f),
        batteryAccent(percent),
        diameter = if (small) 49.dp else if (compact) 58.dp else 80.dp,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value(percent, "%", 0), style = if (small) MaterialTheme.typography.labelMedium
                else MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(t(R.string.battery_2), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun RideDial(
    fraction: Float?,
    accent: Color,
    diameter: Dp,
    description: String? = null,
    strokeWidth: Dp = 5.dp,
    subdivisions: Int = 1,
    showTrack: Boolean = true,
    showGlow: Boolean = true,
    center: @Composable () -> Unit = {},
) {
    val arc by animateFloatAsState(fraction?.times(276f) ?: 0f, tween(330), label = t(R.string.gauge_position))
    val marker by animateColorAsState(accent, tween(420), label = t(R.string.gauge_color))
    val track = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        if (showGlow) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Brush.radialGradient(listOf(marker.copy(alpha = 0.16f), Color.Transparent)))
            }
        }
        Canvas(Modifier.fillMaxSize().padding(6.dp).semantics {
            if (description != null) contentDescription = description
        }) {
            val stroke = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round)
            if (showTrack) drawArc(track, 132f, 276f, useCenter = false, style = stroke)
            if (arc > 0f) {
                if (showGlow) {
                    drawArc(marker.copy(alpha = 0.16f), 132f, arc, useCenter = false,
                        style = Stroke(stroke.width * 2.2f, cap = StrokeCap.Round))
                }
                drawArc(marker, 132f, arc, useCenter = false, style = stroke)
            }
            val tickRadius = size.minDimension / 2 - stroke.width / 2 - 8.dp.toPx()
            for (index in 1 until subdivisions) {
                val sweep = 276f * index / subdivisions
                val radians = Math.toRadians((132f + sweep).toDouble())
                val direction = Offset(cos(radians).toFloat(), sin(radians).toFloat())
                drawLine(if (sweep <= arc) marker else track, this.center + direction * tickRadius,
                    this.center + direction * (tickRadius - 5.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            }
        }
        center()
    }
}

@Composable
internal fun RideChoices(
    labels: List<String>,
    selection: Int,
    choose: (Int) -> Unit,
    role: Role,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val controlHeight = if (compact) 40.dp else 48.dp
    Surface(modifier.fillMaxWidth(), shape = CircleShape, color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = controlHeight).padding(horizontal = 3.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            labels.forEachIndexed { index, label ->
                val active = selection == index
                val background by animateColorAsState(
                    if (active) colors.primaryContainer else colors.surfaceContainerHigh, label = t(R.string.selected_option),
                )
                Surface(
                    Modifier.weight(if (label == t(R.string.settings)) 1.2f else 1f).clip(CircleShape)
                        .selectable(selected = active, role = role, onClick = { choose(index) }),
                    shape = CircleShape,
                    color = background,
                    contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
                ) {
                    Box(Modifier.heightIn(min = controlHeight), contentAlignment = Alignment.Center) {
                        Text(label, style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MotorReadingsScreen(model: DashboardModel, modifier: Modifier, openSummary: () -> Unit) {
    DisposableEffect(model) {
        model.observeInputDiagnostics(true)
        onDispose { model.observeInputDiagnostics(false) }
    }
    val sample = model.displayTelemetry
    val groups = listOf(
        R.string.battery to listOf(DashboardReading.Voltage, DashboardReading.BatteryCurrent,
            DashboardReading.PowerNow, DashboardReading.EnergyLeft),
        R.string.motor to listOf(DashboardReading.MotorTemp, DashboardReading.ControllerTemp,
            DashboardReading.MotorCurrent, DashboardReading.MotorRpm, DashboardReading.Duty),
    )
    SettingsColumn(modifier) {
        if (sample == null) {
            SettingsGroup {
                Text(t(R.string.diagnostics_connect), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            if (sample.faultCode?.let { it != 0 } == true) {
                SettingsGroup {
                    val fault = DashboardReading.Fault
                    Text(t(R.string.diagnostics_fault, fault.reading(sample, model.displayTripMeters, model.displayRide)),
                        Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error)
                }
            }
            groups.forEach { (title, metrics) ->
                val readings = buildList {
                    metrics.forEach { metric ->
                        val reading = metric.reading(sample, model.displayTripMeters, model.displayRide)
                        if (reading != "—") add(metric.label to reading)
                    }
                    if (title == R.string.motor && !model.demo) {
                        val gas = model.diagnosticThrottle?.let {
                            "${value(it.percent, "%", 0)} · ${value(it.voltage, t(R.string.unit_v), 3)}"
                        } ?: "—"
                        add(t(R.string.throttle) to gas)
                        val pedals = model.diagnosticPedals
                        val torque = when {
                            pedals == null -> "—"
                            pedals.fresh -> value(pedals.count.toDouble(), pedals.signal.unitText(), 0)
                            else -> t(R.string.diagnostics_stale_signal)
                        }
                        add(t(R.string.diagnostics_torque_signal) to torque)
                        val cadence = pedals?.takeIf { it.fresh }?.cadence
                        add(t(R.string.cadence) to value(cadence, t(R.string.workout_rpm), 0))
                        model.diagnosticEncoder?.let { encoder ->
                            encoder.angle(sample.positionControlDegrees)?.let {
                                add(t(R.string.diagnostics_rotor_angle) to "${format(it, 1)}°")
                            }
                            add(t(R.string.diagnostics_encoder_offset) to "${format(encoder.offsetDegrees, 1)}°")
                        }
                    }
                }
                if (readings.isNotEmpty()) SettingsGroup(t(title)) {
                    readings.forEachIndexed { index, (label, reading) ->
                        if (index > 0) SettingsGroupDivider()
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(reading, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (model.displayRide.maxSpeed != null) {
            SettingsGroup {
                SettingsLink(t(R.string.ride_summary), PhosphorIcons.Regular.RoadHorizon, onClick = openSummary)
            }
        }
    }
}

@Composable
internal fun RideSummaryScreen(model: DashboardModel, modifier: Modifier) {
    val summary = model.displayRide
    val hasData = summary.maxSpeed != null
    val start = summary.startBattery
    val finish = summary.endBattery
    RideColumn(modifier) {
        if (model.demo) Text(t(R.string.demo_simulated_readings))
        else if (!hasData) Text(t(R.string.ride_summary_will_appear_when_vesc_sends))
        RideRow(t(R.string.distance), distance(summary.meters), t(R.string.battery_2), batteryChange(start, finish))
        RideRow(t(R.string.recording_time), time(summary.recordedMs.takeIf { hasData }),
            t(R.string.moving), time(summary.movingMs.takeIf { hasData }))
        RideRow(t(R.string.moving_average_speed), value(summary.averageSpeed, t(R.string.unit_km_h)),
            t(R.string.max_speed), value(summary.maxSpeed, t(R.string.unit_km_h)))
        RideRow(t(R.string.battery_energy_used), value(summary.consumedWh, t(R.string.unit_wh)),
            t(R.string.peak_battery_power), value(summary.peakBatteryWatts, t(R.string.unit_w), 0))
        val sample = model.displayTelemetry
        RideRow(t(R.string.total_odometer), distance(model.displayOdometerMeters?.toDouble(), 1),
            t(R.string.distance_per_1_battery),
            value(if (!summary.hasGaps && start != null && finish != null && start > finish) summary.meters?.div(1000 * (start - finish))
                   else null, t(R.string.unit_km), 2))
        val metrics = VescRideMetrics.from(sample)
        val unit = t(R.string.unit_wh_km)
        RideRow(t(R.string.estimated_range), distance(model.displayRangeMetres, 1),
            t(R.string.remaining_energy), value(sample?.batteryRemainingWh, t(R.string.unit_wh)))
        RideRow(t(R.string.average_consumption), value(metrics.whPerKm, unit),
            t(R.string.instant_consumption), value(metrics.instantaneousWhPerKm, unit))
        RideRow(t(R.string.distance_since_power_on), distance(sample?.sessionMeters),
            t(R.string.time_since_power_on), time(sample?.uptimeMs))
        RideRow(t(R.string.energy_used_since_power_on), value(sample?.consumedWh, t(R.string.unit_wh)),
            t(R.string.discharge_since_power_on), value(sample?.consumedAh, t(R.string.unit_ah), 2))
        if (hasData && !model.demo) Text(t(R.string.gaps_in_fresh_telemetry_are_excluded),
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun RideModesScreen(model: DashboardModel, modifier: Modifier) {
    var selected by rememberSaveable { mutableStateOf(model.rideMode ?: RideMode.Eco) }
    val profile = model.profiles.getValue(selected)
    val profileStatus = if (model.profileStatus == ProfileStatus.Applied && selected != model.verifiedMode) {
        ProfileStatus.Ready
    } else model.profileStatus
    var advanced by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(selected) { scroll.scrollTo(0) }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        RideModeChoices(selected, { if (!model.profileBusy) selected = it }, modifier = Modifier.padding(vertical = 8.dp))
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            key(selected) {
                val amps = profile.motorAmps ?: 30.0
                val ampUnit = t(R.string.unit_a)
                val wattUnit = t(R.string.unit_w)
                SettingsGroup {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProfileSlider(t(R.string.luna_throttle_amps), amps, null,
                            20.0..100.0, 10.0, model.profileBusy, { value(it, ampUnit, 0) }) {
                            val current = model.profiles.getValue(selected)
                            model.saveRideProfile(selected, current.copy(motorAmps = it,
                                pedalAmps = current.pedalAmps?.coerceAtMost(it)))
                        }
                        ProfileSlider(t(R.string.luna_pas_amps), profile.pedalAmps, null,
                            0.0..amps, 1.0, model.profileBusy, { value(it, ampUnit, 0) }) {
                            model.saveRideProfile(selected, model.profiles.getValue(selected).copy(pedalAmps = it))
                        }
                        ProfileSlider(t(R.string.profile_power_limit), profile.watts?.toDouble(), null,
                            0.0..2500.0, 250.0, model.profileBusy, { value(it, wattUnit, 0) }) {
                            model.saveRideProfile(selected, model.profiles.getValue(selected).copy(watts = it.roundToInt()))
                        }
                    }
                }
                SettingsGroup {
                    WidgetDisclosure(t(R.string.settings_advanced), advanced, { advanced = !advanced },
                        modifier = Modifier.padding(horizontal = 16.dp))
                    if (advanced) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            fun saveTuning(field: RideTuning, amount: Double) {
                                val current = model.profiles.getValue(selected)
                                model.saveRideProfile(selected, current.copy(tuning = current.tuning + (field to amount)))
                            }
                            ProfileSlider(t(R.string.luna_throttle_response), profile.tuning[RideTuning.ThrottleRise], null,
                                0.3..3.0, 0.1, model.profileBusy, { value(it, t(R.string.profile_seconds), 1) },
                                reverse = true) { saveTuning(RideTuning.ThrottleRise, it) }
                            ProfileSlider(t(R.string.luna_throttle_linearity),
                                profile.tuning[RideTuning.ThrottleExpo]?.let { it * 20.0 + 100.0 }, null,
                                0.0..100.0, 1.0, model.profileBusy, { value(it, "%", 0) }) {
                                saveTuning(RideTuning.ThrottleExpo, (it - 100.0) / 20.0)
                            }
                            ProfileSlider(t(R.string.luna_pas_response), profile.tuning[RideTuning.PasRise], null,
                                0.3..1.5, 0.1, model.profileBusy, { value(it, t(R.string.profile_seconds), 1) },
                                reverse = true) { saveTuning(RideTuning.PasRise, it) }
                            ProfileSlider(t(R.string.luna_field_weakening), profile.tuning[RideTuning.FieldWeakening], null,
                                0.0..7.0, 1.0, model.profileBusy, { value(it, ampUnit, 0) }) {
                                saveTuning(RideTuning.FieldWeakening, it)
                            }
                        }
                        SettingsToggle(t(R.string.luna_fixed_throttle), profile.fixedThrottle == true, { enabled ->
                            model.saveRideProfile(selected, model.profiles.getValue(selected).copy(fixedThrottle = enabled))
                        }, enabled = !model.profileBusy)
                        TextButton(onClick = { model.saveRideProfile(selected, selected.lunaPreset()) },
                            enabled = !model.profileBusy, modifier = Modifier.padding(horizontal = 12.dp)) {
                            Text(t(R.string.luna_reset_profile))
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { model.applyRideMode(selected) },
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    enabled = !model.profileBusy && (model.demo || model.connection.state == LinkState.Live),
                ) { Text(t(R.string.profile_apply)) }
                RideProfileIndicator(profileStatus)
            }
        }
    }
}

@Composable
internal fun RideProfileHelp(close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(t(R.string.luna_profile_help)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(t(R.string.luna_help_start))
                val text = listOf(
                    R.string.luna_throttle_amps to R.string.luna_help_throttle_amps,
                    R.string.luna_pas_amps to R.string.luna_help_pas_amps,
                    R.string.luna_power to R.string.luna_help_power,
                    R.string.luna_throttle_response to R.string.luna_help_throttle_response,
                    R.string.luna_throttle_linearity to R.string.luna_help_throttle_linearity,
                    R.string.luna_pas_response to R.string.luna_help_pas_response,
                    R.string.luna_field_weakening to R.string.luna_help_field_weakening,
                    R.string.luna_fixed_throttle to R.string.luna_help_fixed_throttle,
                )
                for ((label, explanation) in text) {
                    Column {
                        Text(t(label), style = MaterialTheme.typography.titleSmall)
                        Text(t(explanation), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(t(R.string.close)) } },
    )
}

@Composable
private fun RideModeChoices(
    selected: RideMode?, choose: (RideMode) -> Unit, compact: Boolean = false, modifier: Modifier = Modifier,
) {
    RideChoices(RideMode.entries.map { it.label }, selected?.ordinal ?: -1,
        { choose(RideMode.entries[it]) }, Role.RadioButton, modifier = modifier, compact = compact)
}

@Composable
internal fun RideProfileIndicator(status: ProfileStatus) {
    val colors = MaterialTheme.colorScheme
    val label = t(status.titleRes)
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        when (status) {
            ProfileStatus.Applying, ProfileStatus.Loading -> CircularProgressIndicator(
                Modifier.size(18.dp).semantics { contentDescription = label }, strokeWidth = 2.dp,
            )
            ProfileStatus.Applied -> Icon(PhosphorIcons.Regular.CheckCircle, label, tint = colors.primary)
            ProfileStatus.Offline -> Icon(PhosphorIcons.Regular.BluetoothSlash, label, tint = colors.onSurfaceVariant)
            ProfileStatus.Ready, ProfileStatus.Demo -> Unit
            else -> {
                var showStatus by remember(status) { mutableStateOf(false) }
                Icon(PhosphorIcons.Regular.WarningCircle, label,
                    Modifier.clickable(role = Role.Button) { showStatus = true }, tint = colors.error)
                if (showStatus) {
                    AlertDialog(
                        onDismissRequest = { showStatus = false },
                        title = { Text(t(R.string.profile_selected)) },
                        text = { Text(label) },
                        confirmButton = {
                            TextButton(onClick = { showStatus = false }) { Text(t(R.string.close)) }
                        },
                    )
                }
            }
        }
    }
}

private val ProfileStatus.titleRes: Int
    get() = when (this) {
        ProfileStatus.Offline -> R.string.profile_status_offline
        ProfileStatus.Loading -> R.string.profile_status_loading
        ProfileStatus.Ready -> R.string.profile_status_ready
        ProfileStatus.Unsupported -> R.string.profile_status_unsupported
        ProfileStatus.StationaryRequired -> R.string.profile_status_stationary
        ProfileStatus.InvalidValues -> R.string.profile_status_invalid
        ProfileStatus.Empty -> R.string.profile_status_empty
        ProfileStatus.Applying -> R.string.profile_status_applying
        ProfileStatus.Applied -> R.string.profile_status_applied
        ProfileStatus.Restored -> R.string.profile_status_restored
        ProfileStatus.Unconfirmed -> R.string.profile_status_unconfirmed
        ProfileStatus.Demo -> R.string.profile_status_demo
    }

@Composable
private fun ProfileSlider(
    label: String,
    saved: Double?,
    active: Double?,
    range: ClosedFloatingPointRange<Double>,
    step: Double,
    busy: Boolean,
    formatValue: (Double?) -> String,
    reverse: Boolean = false,
    save: (Double) -> Unit,
) {
    var draft by remember(saved, active) { mutableStateOf<Double?>(null) }
    val reading = draft ?: saved ?: active
    fun axis(number: Double) = if (reverse) range.start + range.endInclusive - number else number
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (reading != null) Text(formatValue(reading), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (reading != null) Slider(
            value = axis(reading).coerceIn(range).toFloat(),
            onValueChange = { draft = ((axis(it.toDouble()) / step).roundToInt() * step).coerceIn(range) },
            onValueChangeFinished = {
                draft?.let(save)
                draft = null
            },
            valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = formatValue(reading)
            },
        )
    }
}

@Composable
private fun RideColumn(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
    }
}

@Composable
private fun RideRow(leftTitle: String, left: String, rightTitle: String, right: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RideTile(leftTitle, left, Modifier.weight(1f))
        RideTile(rightTitle, right, Modifier.weight(1f))
    }
}

@Composable
internal fun RideTile(title: String, reading: String, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(reading, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

private fun batteryChange(start: Double?, end: Double?): String =
    if (start == null || end == null) "—" else "${format(start, 0)}% → ${format(end, 0)}%"

internal fun time(milliseconds: Long?): String {
    val seconds = milliseconds?.div(1000) ?: return "—"
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    return if (hours > 0) t(R.string.h_min, hours, minutes) else t(R.string.min_sec, minutes, seconds % 60)
}

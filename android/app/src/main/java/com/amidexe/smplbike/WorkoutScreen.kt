package com.amidexe.smplbike

import android.os.Bundle
import android.text.format.DateUtils
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.Bicycle
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.DotsThree
import com.adamglin.phosphoricons.regular.Heart
import com.adamglin.phosphoricons.regular.Pause
import com.adamglin.phosphoricons.regular.Play

internal val WORKOUT_CARD_HEIGHT = 184.dp

internal enum class WorkoutStartMode(private val title: Int) {
    Regular(R.string.workout_mode_regular), Pulse(R.string.workout_pulse_plan);

    val label get() = t(title)
}

internal fun CyclingWorkout.statusLabel() = t(when {
    autoResumeUntilMs != null -> R.string.workout_auto_paused
    pausedSinceMs != null -> R.string.workout_paused
    else -> R.string.ride_recording
})

@Composable
internal fun WorkoutDiscardDialog(dismiss: () -> Unit, discard: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(t(R.string.workout_cancel_title)) },
        text = { Text(t(R.string.workout_cancel_summary)) },
        confirmButton = {
            TextButton(onClick = discard) {
                Text(t(R.string.workout_discard), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(t(R.string.cancel)) } },
    )
}

@Composable
internal fun ActiveWorkoutLink(model: DashboardModel, open: () -> Unit) {
    val workouts = model.displayWorkouts
    val active = workouts.active ?: return
    val paused = active.pausedSinceMs != null
    var progress by remember(active.id, paused) { mutableStateOf(workouts.snapshot() ?: active) }
    LaunchedEffect(active.id, paused) {
        while (!paused) {
            delay(1000)
            progress = workouts.snapshot() ?: break
        }
    }
    val summary = listOfNotNull(
        active.statusLabel(),
        DateUtils.formatElapsedTime(progress.durationMs / 1000),
        progress.meters?.let(::workoutDistance),
    ).joinToString(" · ")
    ListItem(
        modifier = Modifier.clickable(role = Role.Button, onClick = open),
        headlineContent = { Text(t(R.string.workout_live_status), style = MaterialTheme.typography.bodyMedium) },
        supportingContent = { Text(summary, style = MaterialTheme.typography.bodySmall) },
        leadingContent = { Icon(PhosphorIcons.Regular.Heart, null, Modifier.size(22.dp)) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = if (paused) model::resumeWorkout else model::pauseWorkout) {
                    Icon(if (paused) PhosphorIcons.Regular.Play else PhosphorIcons.Regular.Pause,
                        t(if (paused) R.string.workout_resume else R.string.workout_pause))
                }
                Icon(PhosphorIcons.Regular.CaretRight, null, Modifier.size(16.dp))
            }
        },
        colors = settingsRowColors(),
    )
}

@Composable
internal fun WorkoutScreen(
    model: DashboardModel,
    modifier: Modifier,
    listState: LazyListState,
    openActiveWorkout: () -> Unit,
    openWorkout: (String) -> Unit,
) {
    val workouts = model.displayWorkouts
    var deleteId by rememberSaveable(model.demo) { mutableStateOf<String?>(null) }
    var copyId by rememberSaveable(model.demo) { mutableStateOf<String?>(null) }
    var actionsId by rememberSaveable(model.demo) { mutableStateOf<String?>(null) }
    var traceExportId by rememberSaveable { mutableStateOf<String?>(null) }
    val traceAvailableId by produceState<String?>(null, actionsId, model.demo) {
        value = actionsId?.takeIf { !model.demo && model.hasWorkoutTrace(it) }
    }
    val traceDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val id = traceExportId
        traceExportId = null
        if (uri != null && id != null) model.exportWorkoutTrace(id, uri)
    }
    val healthSync = model.healthSync
    val deletion = healthSync.deletion.takeUnless { model.demo }
    val deletionPermissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        val request = healthSync.deletion
        if (request?.status == HealthSyncStatus.PermissionRequired && granted.containsAll(request.missingPermissions)) {
            healthSync.deleteWorkout(request.workoutId)
        }
    }
    val copyPermissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        val request = healthSync.copy
        if (request?.workoutId == copyId && request?.status == WorkoutCopyStatus.PermissionRequired &&
            granted.containsAll(request.missingPermissions)
        ) {
            healthSync.recoverWorkoutCopy(request.workoutId)
        }
    }
    val locale = BuddyPresentation.language.locale
    val zone = ZoneId.systemDefault()
    val clock = remember(locale, zone) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
    val year = LocalDate.now(zone).year
    val monthAndDay = remember(locale) { DateTimeFormatter.ofPattern("d MMMM", locale) }
    val fullDay = remember(locale) { DateTimeFormatter.ofPattern("d MMMM uuuu", locale) }
    val byDay = remember(workouts.history, zone) {
        workouts.history.groupBy { Instant.ofEpochMilli(it.startedMs).atZone(zone).toLocalDate() }
    }
    val firstDay = byDay.keys.firstOrNull()
    val lastWorkoutId = workouts.history.lastOrNull()?.id
    val colors = MaterialTheme.colorScheme
    val roundTop = RoundedCornerShape(topStart = BikeCardRadius, topEnd = BikeCardRadius)
    val roundBottom = RoundedCornerShape(bottomStart = BikeCardRadius, bottomEnd = BikeCardRadius)
    LazyColumn(
        modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
    ) {
        if (workouts.active != null) {
            item(key = "active-workout") {
                SettingsGroup {
                    ActiveWorkoutLink(model, openActiveWorkout)
                }
            }
        }
        item(key = "history") {
            Text(t(R.string.workout_history_short), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 12.dp))
        }
        if (byDay.isEmpty()) {
            item {
                SettingsGroup {
                    Text(t(R.string.workout_no_history), style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                }
            }
        }
        for ((day, sessions) in byDay) {
            item(key = day.toString()) {
                Column(Modifier.historySurface(colors.surfaceContainerLow, roundTop.takeIf { day == firstDay })) {
                    if (day != firstDay) WorkoutHistoryDivider()
                    Text((if (day.year == year) monthAndDay else fullDay).format(day),
                        style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
                }
            }
            items(sessions, key = { it.id }) { session ->
                val startedAt = clock.format(Date(session.startedMs))
                Column(Modifier.historySurface(colors.surfaceContainerLow, roundBottom.takeIf { session.id == lastWorkoutId })) {
                    if (session.id != sessions.first().id) WorkoutHistoryDivider()
                    Box {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).combinedClickable(
                                role = Role.Button,
                                onLongClickLabel = t(R.string.workout_actions),
                                onLongClick = { actionsId = session.id },
                                onClick = { openWorkout(session.id) },
                            ).padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(PhosphorIcons.Regular.Bicycle, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text(startedAt, style = MaterialTheme.typography.bodyLarge)
                                session.outdoorDistance()?.let {
                                    Text(workoutDistance(it), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                }
                            }
                            Text(workoutDuration(session.durationMs), style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant)
                            Icon(PhosphorIcons.Regular.CaretRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                        }
                        DropdownMenu(expanded = actionsId == session.id, onDismissRequest = { actionsId = null }) {
                            if (!model.demo && !session.healthDeletionPending) {
                                DropdownMenuItem(
                                    text = { Text(t(R.string.workout_copy_action)) },
                                    enabled = !healthSync.workoutActionInProgress && !model.backupBusy,
                                    onClick = {
                                        actionsId = null
                                        copyId = session.id
                                        healthSync.recoverWorkoutCopy(session.id)
                                    },
                                )
                            }
                            if (!model.demo && traceAvailableId == session.id && !session.healthDeletionPending) {
                                DropdownMenuItem(
                                    text = { Text(t(R.string.workout_trace_export)) },
                                    onClick = {
                                        actionsId = null
                                        traceExportId = session.id
                                        traceDocument.launch("smpl-bike-${session.id.take(8)}-pedals.txt")
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(t(R.string.workout_delete), color = colors.error) },
                                enabled = model.demo || !healthSync.workoutActionInProgress && !model.backupBusy,
                                onClick = { actionsId = null; deleteId = session.id },
                            )
                        }
                    }
                }
            }
        }
    }
    val request = healthSync.copy?.takeIf { !model.demo && it.workoutId == copyId }
    if (request != null) {
        val meters = workouts.history.firstOrNull { it.id == request.workoutId }?.outdoorDistance()
        WorkoutCopyDialog(
            request, meters,
            close = { copyId = null },
            retry = { healthSync.recoverWorkoutCopy(request.workoutId) },
            allow = { copyPermissions.launch(request.missingPermissions) },
        )
    }
    workouts.history.firstOrNull { it.id == deleteId }?.let { session ->
        val current = deletion?.takeIf { it.workoutId == session.id }
        val deleting = current?.status == HealthSyncStatus.Syncing
        val message = when (current?.status) {
            HealthSyncStatus.Syncing -> R.string.workout_deleting
            HealthSyncStatus.PermissionRequired -> R.string.workout_delete_permission
            HealthSyncStatus.Unavailable -> R.string.workout_delete_unavailable
            HealthSyncStatus.Failed -> R.string.workout_delete_failed
            else -> if (!model.demo && healthSync.mayHaveExport(session)) R.string.workout_delete_exported
                else R.string.workout_delete_local
        }
        AlertDialog(
            onDismissRequest = { if (!deleting) deleteId = null },
            title = { Text(t(R.string.workout_delete_title)) },
            text = { Text(t(message)) },
            confirmButton = {
                TextButton(enabled = !deleting, onClick = {
                    when {
                        model.demo -> {
                            deleteId = null
                            workouts.deleteFromHistory(session.id)
                        }
                        current?.status == HealthSyncStatus.PermissionRequired ->
                            deletionPermissions.launch(current.missingPermissions)
                        else -> healthSync.deleteWorkout(session.id)
                    }
                }) {
                    Text(t(when (current?.status) {
                        HealthSyncStatus.PermissionRequired -> R.string.workout_health_allow
                        HealthSyncStatus.Failed, HealthSyncStatus.Unavailable -> R.string.workout_health_retry
                        else -> R.string.workout_delete
                    }), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                if (!deleting) TextButton(onClick = { deleteId = null }) {
                    Text(t(if (current == null) R.string.cancel else R.string.close))
                }
            },
        )
    }
}

@Composable
private fun WorkoutCopyDialog(
    request: WorkoutCopy,
    meters: Double?,
    close: () -> Unit,
    retry: () -> Unit,
    allow: () -> Unit,
) {
    val working = request.status == WorkoutCopyStatus.Working
    val verified = request.status == WorkoutCopyStatus.Present || request.status == WorkoutCopyStatus.Restored
    val message = t(when (request.status) {
        WorkoutCopyStatus.Working -> R.string.workout_copy_working
        WorkoutCopyStatus.Present -> R.string.workout_copy_present
        WorkoutCopyStatus.Restored -> R.string.workout_copy_restored
        WorkoutCopyStatus.Sent -> R.string.workout_copy_sent
        WorkoutCopyStatus.PermissionRequired -> R.string.workout_health_permission
        WorkoutCopyStatus.Unavailable -> R.string.workout_health_unavailable
        WorkoutCopyStatus.Failed -> R.string.workout_copy_failed
    })
    AlertDialog(
        onDismissRequest = { if (!working) close() },
        title = { Text(t(R.string.workout_copy_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                if (verified && meters != null) Text(t(R.string.workout_copy_distance, workoutDistance(meters)))
                if (verified || request.status == WorkoutCopyStatus.Sent) Text(t(R.string.workout_copy_google_health))
                if (working) LinearProgressIndicator()
            }
        },
        confirmButton = {
            when (request.status) {
                WorkoutCopyStatus.Working -> Unit
                WorkoutCopyStatus.PermissionRequired -> TextButton(onClick = allow) { Text(t(R.string.workout_health_allow)) }
                WorkoutCopyStatus.Failed, WorkoutCopyStatus.Unavailable ->
                    TextButton(onClick = retry) { Text(t(R.string.workout_health_retry)) }
                else -> TextButton(onClick = close) { Text(t(R.string.close)) }
            }
        },
        dismissButton = {
            if (request.status == WorkoutCopyStatus.PermissionRequired || request.status == WorkoutCopyStatus.Failed ||
                request.status == WorkoutCopyStatus.Unavailable
            ) TextButton(onClick = close) { Text(t(R.string.close)) }
        },
    )
}

private fun Modifier.historySurface(color: Color, shape: Shape?): Modifier =
    fillMaxWidth().then(if (shape != null) Modifier.clip(shape) else Modifier).background(color)

@Composable
internal fun StoredWorkoutDetail(workouts: WorkoutRecorder, id: String, modifier: Modifier) {
    val workout by produceState<CyclingWorkout?>(null, workouts, id) { value = workouts.loadWorkout(id) }
    workout?.let { WorkoutDetailScreen(it, modifier) }
}

@Composable
private fun WorkoutHistoryDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BikeDividerAlpha))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkoutStartSheet(
    model: DashboardModel,
    mode: WorkoutStartMode,
    selectMode: (WorkoutStartMode) -> Unit,
    openZones: () -> Unit,
    dismiss: () -> Unit,
) {
    val guided = mode == WorkoutStartMode.Pulse
    val range = model.displayPulseRange.takeIf { guided }
    val needsTarget = guided && range == null

    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = BikeSheetRadius, topEnd = BikeSheetRadius),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(t(R.string.workout_new), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp))
            Column(Modifier.selectableGroup()) {
                for (option in WorkoutStartMode.entries) {
                    val selected = option == mode
                    ListItem(
                        modifier = Modifier.selectable(selected, role = Role.RadioButton) { selectMode(option) },
                        headlineContent = { Text(option.label, style = MaterialTheme.typography.bodyLarge) },
                        leadingContent = {
                            Icon(if (option == WorkoutStartMode.Pulse) PhosphorIcons.Regular.Heart else PhosphorIcons.Regular.Bicycle,
                                null, Modifier.size(22.dp))
                        },
                        trailingContent = { RadioButton(selected, onClick = null) },
                        colors = settingsRowColors(),
                    )
                }
            }
            if (range != null) {
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button, onClick = openZones),
                    headlineContent = { Text(t(R.string.pulse_target_summary, range.low, range.high),
                        style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { Icon(PhosphorIcons.Regular.CaretRight, null, Modifier.size(16.dp)) },
                    colors = settingsRowColors(),
                )
            }
            Button(
                onClick = {
                    if (needsTarget) {
                        openZones()
                    } else {
                        dismiss()
                        if (guided) model.startPulseWorkout() else model.startWorkout()
                    }
                },
                enabled = model.canStartWorkout,
                modifier = Modifier.align(Alignment.End).padding(end = 16.dp, top = 8.dp),
            ) {
                Text(t(if (needsTarget) R.string.workout_set_pulse_target else R.string.bike_start_workout))
            }
        }
    }
}

@Composable
private fun WorkoutMetric(label: String, reading: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(reading, style = MaterialTheme.typography.headlineMedium)
        Text(label, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal enum class WorkoutLayout { Details, Instrument }

@Composable
internal fun RideWorkoutControl(
    model: DashboardModel,
    style: RideCardStyle? = null,
    layout: WorkoutLayout = WorkoutLayout.Details,
    showBikeReadings: Boolean = true,
) {
    val compact = layout != WorkoutLayout.Details
    val workouts = model.displayWorkouts
    val active = workouts.active ?: return
    val paused = active.pausedSinceMs != null
    val hasPauseButtons = layout == WorkoutLayout.Instrument && paused
    var progress by remember(active.id, paused) { mutableStateOf<CyclingWorkout?>(active) }
    LaunchedEffect(active.id, paused) {
        while (true) {
            progress = workouts.snapshot()
            if (paused) break
            delay(1000)
        }
    }
    val elapsed = progress?.durationMs
    val pedal = model.displayPedaling
    val target = active.pulseTarget
    val step = target?.let { pulseWorkoutStep(elapsed ?: 0L) }
    val pulseZone = model.displayPulse?.let { target?.zone(it) }
    val steadyCue = if (step?.stage == PulseWorkoutStage.Steady) when (pulseZone) {
        HeartRateZone.Below -> t(R.string.workout_pulse_increase)
        HeartRateZone.Above, HeartRateZone.Warning -> t(R.string.workout_pulse_ease)
        HeartRateZone.InRange -> t(R.string.on_target)
        null -> t(R.string.workout_pulse_waiting)
    } else null
    val label = when {
        paused -> t(R.string.workout_paused)
        step != null && steadyCue != null -> "${time(step.remainingMs)} · $steadyCue"
        step != null -> time(step.remainingMs)
        target != null -> t(R.string.workout_pulse_plan_complete)
        else -> time(elapsed)
    }
    var menu by remember(active.id) { mutableStateOf(false) }
    var confirmCancel by rememberSaveable(active.id) { mutableStateOf(false) }
    val actionColors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
    val controls: @Composable () -> Unit = {
        if (!compact) {
            TextButton(onClick = if (paused) model::resumeWorkout else model::finishWorkout, colors = actionColors) {
                Text(t(if (paused) R.string.workout_resume else R.string.workout_finish_short),
                    style = MaterialTheme.typography.titleMedium)
            }
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(PhosphorIcons.Regular.DotsThree, t(R.string.workout_actions))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (paused && compact && !hasPauseButtons) {
                    DropdownMenuItem(text = { Text(t(R.string.workout_resume)) }, onClick = {
                        menu = false
                        model.resumeWorkout()
                    })
                }
                if (!paused) {
                    DropdownMenuItem(text = { Text(t(R.string.workout_pause)) }, onClick = {
                        menu = false
                        model.pauseWorkout()
                    })
                }
                if ((compact || paused) && !hasPauseButtons) {
                    DropdownMenuItem(text = { Text(t(R.string.workout_finish_short)) }, onClick = {
                        menu = false
                        model.finishWorkout()
                    })
                }
                DropdownMenuItem(text = { Text(t(R.string.workout_cancel)) }, onClick = {
                    menu = false
                    confirmCancel = true
                })
            }
        }
    }
    if (confirmCancel) {
        WorkoutDiscardDialog(
            dismiss = { confirmCancel = false },
            discard = { confirmCancel = false; model.cancelWorkout() },
        )
    }
    val watts = pedal?.sample?.watts
    val rpm = pedal?.sample?.rpm
    val pulse = model.displayPulse
    val guidance = if (target == null || paused) null else if (step == null) t(R.string.workout_pulse_plan_complete)
    else listOfNotNull(t(step.stage.titleRes), workoutDuration(step.remainingMs), steadyCue).joinToString(" · ")
    if (layout == WorkoutLayout.Instrument) {
        val title = t(if (paused) R.string.workout_paused_title else R.string.workout_title)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .9f)) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    controls()
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RidePanelValue(DashboardValue(t(R.string.recording_time), DateUtils.formatElapsedTime((elapsed ?: 0L) / 1000)),
                        Modifier.weight(1f), MaterialTheme.typography.headlineMedium)
                    progress?.meters?.takeIf { paused || showBikeReadings && model.rideFocus != RideFocus.Distance }?.let {
                        RidePanelValue(dashboardValue(t(R.string.workout_live_distance), it / 1000, t(R.string.unit_km), decimals = 2),
                            Modifier.weight(1f), MaterialTheme.typography.headlineMedium)
                    }
                }
                if (paused) {
                    if (!showBikeReadings) {
                        Text(t(R.string.workout_paused_connect), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = model::resumeWorkout, modifier = Modifier.weight(1f)) {
                            Text(t(R.string.workout_resume))
                        }
                        TextButton(onClick = model::finishWorkout, modifier = Modifier.weight(1f)) {
                            Text(t(R.string.workout_finish_short))
                        }
                    }
                } else if (showBikeReadings) {
                    guidance?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    val metrics = listOfNotNull(
                        watts?.takeUnless { model.rideFocus == RideFocus.Power }
                            ?.let { dashboardValue(t(R.string.workout_power_label), it, t(R.string.unit_w), approximate = true) },
                        rpm?.let { dashboardValue(t(R.string.cadence), it, t(R.string.workout_rpm)) },
                    )
                    if (metrics.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            metrics.forEach {
                                RidePanelValue(it, Modifier.weight(1f), MaterialTheme.typography.headlineSmall)
                            }
                        }
                    }
                }
            }
        }
        return
    }
    val waiting = when {
        pedal != null || model.demo -> null
        model.connection.state != LinkState.Live -> t(R.string.workout_pedals_disconnected)
        model.pedalChannelResponding -> t(R.string.workout_pedals_stale)
        else -> t(R.string.workout_pedals_no_reply)
    }
    val title = t(if (paused) R.string.workout_title else step?.stage?.titleRes ?: R.string.workout_title)
    if (style == null) {
        val measurements = buildList {
            watts?.let { add(t(R.string.workout_power_label) to "≈${value(it, t(R.string.unit_w), 0)}") }
            rpm?.let { add(t(R.string.cadence) to value(it, t(R.string.workout_rpm), 0)) }
            pulse?.let { add(t(R.string.heart_rate) to t(R.string.bpm_2, it)) }
            val torque = pedal?.torqueNm?.let { value(it, t(R.string.workout_nm)) }
                ?: pedal?.let { value(it.torqueCounts.toDouble(), it.signal.unitText(), 0) }
            torque?.let { add(pedal?.signal.titleText() to it) }
        }
        SettingsGroup {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (paused) t(R.string.workout_paused) else title,
                        Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    controls()
                }
                Text(time(if (paused) elapsed ?: 0L else step?.remainingMs ?: elapsed ?: 0L),
                    style = MaterialTheme.typography.headlineMedium)
                if (target != null && !paused) {
                    val guidance = if (step == null) t(R.string.workout_pulse_plan_complete) else steadyCue
                    guidance?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                }
                for (row in measurements.chunked(2)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for ((metric, reading) in row) WorkoutMetric(metric, reading, Modifier.weight(1f))
                    }
                }
                waiting?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            }
        }
        return
    }
    RideInstrumentCard(title, label, style,
        action = { Row(verticalAlignment = Alignment.CenterVertically) { controls() } },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Column(Modifier.weight(1.1f)) {
                val power = value(watts, t(R.string.unit_w), 0)
                RideReading(if (watts == null) power else "≈$power", compact = true)
                Text(t(R.string.workout_pedaling_power), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)

            }
            RideDetail(t(R.string.cadence), value(rpm, t(R.string.workout_rpm), 0), Modifier.weight(1f))
            RideDetail(t(R.string.heart_rate), value(pulse?.toDouble(), t(R.string.unit_bpm), 0), Modifier.weight(1f))
            val torque = if (pedal?.torqueNm != null) value(pedal.torqueNm, t(R.string.workout_nm))
                else value(pedal?.torqueCounts?.toDouble(), pedal?.signal.unitText(), 0)
            RideDetail(pedal?.signal.titleText(), torque, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                waiting?.let { Text(it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
            }
        }
    }
}

@Composable
internal fun RiderWeightDialog(
    kg: Double,
    units: BuddyUnits,
    unit: String,
    close: () -> Unit,
    save: (Double) -> Unit,
) {
    val initial = format(units.mass(kg), 2)
    var input by rememberSaveable { mutableStateOf(initial) }
    val adjusted = input.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(t(R.string.rider_weight)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.filter { ch -> ch in '0'..'9' || ch == '.' || ch == ',' }.take(8) },
                label = { Text(unit) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(enabled = adjusted != null, onClick = {
                adjusted?.let { save(if (input == initial) kg else units.kilograms(it)) }
            }) { Text(t(R.string.save_on_phone)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(t(R.string.cancel)) } },
    )
}

@Composable
internal fun WorkoutDetailScreen(session: CyclingWorkout, modifier: Modifier) {
    val locale = BuddyPresentation.language.locale
    val start = remember(session.startedMs, locale) {
        DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT, locale).format(Date(session.startedMs))
    }
    val load = remember(session) { session.workoutLoad() }
    val hasCharts = session.endedMs > session.startedMs && (session.pedaling.size > 1 || session.pulse.size > 1)
    var tab by rememberSaveable(session.id) { mutableStateOf(0) }
    val summaryScroll = rememberScrollState()
    val chartsScroll = rememberScrollState()
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(start, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 12.dp))
        if (hasCharts) {
            RideChoices(listOf(t(R.string.workout_overview), t(R.string.workout_charts)), tab, { tab = it }, Role.Tab)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(if (tab == 1) chartsScroll else summaryScroll)
                .padding(top = if (hasCharts) 16.dp else 0.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (tab == 1 && hasCharts) WorkoutCharts(session, load)
            else WorkoutReadings(session, load)
        }
    }
}

internal data class WorkoutLoad(val cadence: Double?, val maximumCadence: Double?, val work: RiderWork)

private fun CyclingWorkout.workoutLoad(): WorkoutLoad {
    val cadence = pedaling.filter { it.hasValidCadence && it.rpm > 0 }
    return WorkoutLoad(
        cadence = cadence.takeIf { it.isNotEmpty() }?.let { it.sumOf(PedalSample::rpm) / it.size },
        maximumCadence = cadence.maxOfOrNull(PedalSample::rpm),
        work = pedaling.riderWork(),
    )
}

private data class WorkoutReading(val label: String, val reading: String, val detail: String? = null)

@Composable
private fun WorkoutReadings(session: CyclingWorkout, load: WorkoutLoad) {
    val ride = buildList {
        if (session.pausedMs > 0) {
            add(WorkoutReading(t(R.string.recording_time), workoutDuration(session.durationMs),
                t(R.string.workout_with_pauses, workoutDuration(session.endedMs - session.startedMs))))
        } else {
            add(WorkoutReading(t(R.string.workout_duration), workoutDuration(session.durationMs)))
        }
        session.outdoorDistance()?.let {
            add(WorkoutReading(t(R.string.distance), workoutDistance(it)))
        }
        if (session.type == CyclingWorkoutType.Outdoor && session.movingMs > 0) {
            add(WorkoutReading(t(R.string.moving), workoutDuration(session.movingMs)))
        }
    }
    WorkoutReadingsGroup(ride)

    val metrics = buildList {
        session.averagePulse?.let {
            val unit = t(R.string.unit_bpm)
            add(WorkoutReading(t(R.string.pulse_average), value(it, unit, 0),
                t(R.string.workout_maximum, value(session.maximumPulse, unit, 0))))
        }
        load.cadence?.let {
            val unit = t(R.string.workout_rpm)
            add(WorkoutReading(t(R.string.workout_cadence_average), value(it, unit, 0),
                t(R.string.workout_maximum, value(load.maximumCadence, unit, 0))))
        }
        load.work.averageWatts?.let {
            add(WorkoutReading(t(R.string.workout_power_average), "≈${value(it, t(R.string.unit_w), 0)}"))
            add(WorkoutReading(t(R.string.workout_work), value(load.work.joules / 1000, t(R.string.workout_kj), 1),
                t(R.string.workout_power_coverage, workoutDuration(load.work.measuredMs))))
        }
    }
    if (metrics.isNotEmpty()) WorkoutReadingsGroup(metrics, t(R.string.workout_load))

    session.pulseTarget?.let { target ->
        val times = session.pulse.pulseZoneTime(target)
        val total = times.values.sum()
        if (total > 0) {
            SettingsGroup(t(R.string.time_in_zones)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(t(R.string.pulse_target_summary, target.low, target.high),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    times.entries.sortedBy { it.key.ordinal }.forEach { (zone, elapsed) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(zone.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(workoutDuration(elapsed), style = MaterialTheme.typography.bodyMedium)
                        }
                        LinearProgressIndicator(progress = { elapsed.toFloat() / total },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                            color = pulseZoneColor(zone), gapSize = 0.dp, drawStopIndicator = {})
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkoutReadingsGroup(readings: List<WorkoutReading>, title: String? = null) {
    val type = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SettingsGroup(title) {
        readings.forEachIndexed { index, reading ->
            if (index > 0) WorkoutHistoryDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(reading.label, style = type.bodyMedium)
                    reading.detail?.let { Text(it, style = type.bodySmall, color = muted) }
                }
                Text(reading.reading, Modifier.weight(.7f), style = type.bodyLarge, textAlign = TextAlign.End)
            }
        }
    }
}

private fun workoutDuration(milliseconds: Long): String =
    if (milliseconds < 60_000) t(R.string.workout_short_duration, milliseconds / 1000) else time(milliseconds)

internal fun CyclingWorkout.exportHealthRecords() = healthRecords(
    estimatedNote = t(R.string.workout_estimated_power_note),
    title = outdoorDistance()?.let { meters ->
        t(R.string.workout_health_title, workoutDistance(meters))
    },
    details = workoutSummaryLines().takeIf { it.isNotEmpty() }?.joinToString("\n"),
)

private fun workoutDistance(meters: Double?): String =
    meters?.let { "${format(it / 1_000, 2)} ${t(R.string.unit_km)}" } ?: "—"

private fun CyclingWorkout.workoutSummaryLines(): List<String> = buildList {
    val bpm = t(R.string.unit_bpm)
    if (pulse.isNotEmpty()) {
        add(t(R.string.workout_pulse_summary, value(averagePulse, bpm, 0), value(maximumPulse, bpm, 0)))
    }
    val load = workoutLoad()
    load.cadence?.let { cadence ->
        val rpm = t(R.string.workout_rpm)
        add(t(R.string.workout_cadence_summary, value(cadence, rpm, 0), value(load.maximumCadence, rpm, 0)))
    }
    val work = load.work
    work.averageWatts?.let {
        add(t(R.string.workout_rider_work, "≈${value(it, t(R.string.unit_w), 0)}",
            value(work.joules / 1_000, t(R.string.workout_kj), 1), time(work.measuredMs)))
    }
}

class WorkoutPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            setPadding(32, 48, 32, 32)
            textSize = 16f
            text = t(R.string.workout_export_explained)
        })
    }
}

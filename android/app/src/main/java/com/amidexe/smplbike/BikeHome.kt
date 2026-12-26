package com.amidexe.smplbike

import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.Bicycle
import com.adamglin.phosphoricons.regular.Bluetooth
import com.adamglin.phosphoricons.regular.Gauge
import com.adamglin.phosphoricons.regular.Heart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

@Composable
internal fun BikeHome(
    model: DashboardModel,
    bike: BikeProfile,
    modifier: Modifier,
    openConnection: () -> Unit,
    openRide: () -> Unit,
    openWorkouts: () -> Unit,
) {
    val activeWorkout = model.displayWorkouts.active != null
    val colors = MaterialTheme.colorScheme
    val order = model.bikeHomeOrder
    val centers = remember { mutableMapOf<BikeHomeCard, Float>() }
    var dragged by remember { mutableStateOf<BikeHomeCard?>(null) }
    var offset by remember { mutableStateOf(0f) }
    val haptics = LocalHapticFeedback.current
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val largeText = LocalDensity.current.fontScale > 1.2f
        val stackedPhoto = maxWidth < 300.dp || largeText
        val scroll = maxHeight < 395.dp || largeText
        Column(Modifier.fillMaxSize().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(top = 8.dp, bottom = 12.dp)) {
            order.forEachIndexed { index, card ->
                key(card) {
                    val joinsPrevious = index > 0 && card != BikeHomeCard.Bike && order[index - 1] != BikeHomeCard.Bike
                    val joinsNext = index < order.lastIndex && card != BikeHomeCard.Bike && order[index + 1] != BikeHomeCard.Bike
                    val shape = when {
                        joinsPrevious -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
                        joinsNext -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
                        else -> MaterialTheme.shapes.medium
                    }
                    val actions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(t(R.string.move_up, t(card.titleRes))) {
                            model.moveBikeHomeCard(card, -1)
                        })
                        if (index < order.lastIndex) add(CustomAccessibilityAction(t(R.string.move_down, t(card.titleRes))) {
                            model.moveBikeHomeCard(card, 1)
                        })
                    }
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(top = if (index == 0) 0.dp else if (joinsPrevious) 2.dp else 12.dp)
                            .zIndex(if (dragged == card) 1f else 0f)
                            .onGloballyPositioned { centers[card] = it.positionInRoot().y + it.size.height / 2f }
                            .semantics { customActions = actions }
                            .pointerInput(card, order) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        dragged = card
                                        offset = 0f
                                    },
                                    onDragCancel = { dragged = null; offset = 0f },
                                    onDragEnd = {
                                        centers[card]?.let { origin ->
                                            val target = order.indices.minBy { targetIndex ->
                                                abs((centers[order[targetIndex]] ?: origin) - origin - offset)
                                            }
                                            model.moveBikeHomeCard(card, target - index)
                                        }
                                        dragged = null
                                        offset = 0f
                                    },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                }
                            },
                    ) {
                        Surface(Modifier.fillMaxWidth().graphicsLayer { translationY = if (dragged == card) offset else 0f },
                            shape = shape, color = colors.surfaceContainerLow,
                            shadowElevation = if (dragged == card) 4.dp else 0.dp) {
                            when (card) {
                                BikeHomeCard.Bike -> Column {
                                    BikeOverview(model, bike, stackedPhoto, openConnection)
                                    Surface(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp),
                                        color = colors.outlineVariant.copy(alpha = .55f)) {}
                                    BikeBattery(model)
                                }
                                BikeHomeCard.Dashboard -> if (activeWorkout) {
                                    ActiveWorkoutLink(model, openRide)
                                } else {
                                    SettingsLink(t(card.titleRes), PhosphorIcons.Regular.Gauge, model.rideMode?.label, openRide)
                                }
                                BikeHomeCard.Workout -> SettingsLink(t(card.titleRes), PhosphorIcons.Regular.Heart,
                                    t(R.string.bike_workouts_link), openWorkouts)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BikeOverview(model: DashboardModel, bike: BikeProfile, stackedPhoto: Boolean, openConnection: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerLow
    val tint = lerp(base, colors.secondaryContainer, .48f)
    val plate = if (bike.showPhoto) Modifier.background(Brush.horizontalGradient(.35f to base, 1f to tint)) else Modifier
    val content = Modifier.fillMaxWidth().then(plate).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
    val identity: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            bike.name.trim().takeIf(String::isNotEmpty)?.let {
                Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            model.displayOdometerMeters?.let { meters ->
                val odometer = dashboardValue(t(R.string.bike_mileage), meters / 1000.0, t(R.string.unit_km), decimals = 2)
                DashboardNumber(odometer.value, odometer.unit, MaterialTheme.typography.headlineSmall)
                Text(odometer.label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Row(Modifier.clickable(role = Role.Button, onClick = openConnection).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(PhosphorIcons.Regular.Bluetooth, null, Modifier.size(17.dp), tint = colors.primary)
                Text(bikeConnection(model), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
    if (stackedPhoto && bike.showPhoto) {
        Column(content, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            identity(Modifier.fillMaxWidth())
            BikePhoto(bike.photoUri?.let(Uri::parse), Modifier.align(Alignment.CenterHorizontally))
        }
    } else {
        Row(content, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            identity(Modifier.weight(1f))
            if (bike.showPhoto) BikePhoto(bike.photoUri?.let(Uri::parse))
        }
    }
}

@Composable
private fun BikeBattery(model: DashboardModel) {
    val liveCharge = model.displayTelemetry?.batteryPercent?.takeIf { it in 0.0..100.0 }
    val lastCharge = if (liveCharge == null && !model.demo) model.lastBikeCharge else null
    val charge = liveCharge ?: lastCharge?.percent
    val range = model.displayRangeMetres
    val colors = MaterialTheme.colorScheme
    val chargeLabel = if (lastCharge == null) t(R.string.bike_charge_short) else {
        val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, BuddyPresentation.language.locale)
            .format(Date(lastCharge.measuredAtMs))
        t(R.string.bike_charge_last, date)
    }
    val reading: @Composable (String, Double?, String, Boolean) -> Unit = { label, number, unit, trailing ->
        Column(horizontalAlignment = if (trailing) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val amount = number?.let { dashboardValue(label, it, unit) } ?: DashboardValue(label, "—")
            val style = MaterialTheme.typography.headlineSmall
            DashboardNumber(amount.value, amount.unit, if (lastCharge == null) style else style.copy(color = colors.onSurfaceVariant))
            Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { reading(chargeLabel, charge, "%", false) }
            if (lastCharge == null) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.TopEnd) {
                    reading(t(R.string.estimated_range), range?.div(1000.0), t(R.string.unit_km), true)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
            charge?.let {
                Box(Modifier.fillMaxWidth((it / 100).toFloat().coerceIn(0f, 1f)).fillMaxHeight()
                    .clip(CircleShape).background(if (lastCharge == null) colors.primary else colors.onSurfaceVariant))
            }
        }
    }
}

@Composable
private fun BikePhoto(uri: Uri?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val custom by produceState<ImageBitmap?>(null, uri) {
        value = uri?.let {
            withContext(Dispatchers.IO) {
                try {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, it)) { decoder, info, _ ->
                        val size = info.size
                        val ratio = (960f / maxOf(size.width, size.height)).coerceAtMost(1f)
                        decoder.setTargetSize((size.width * ratio).toInt().coerceAtLeast(1), (size.height * ratio).toInt().coerceAtLeast(1))
                    }.asImageBitmap()
                } catch (_: java.io.IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
        }
    }
    val image = custom
    val thumbnail = modifier.size(width = 112.dp, height = 74.dp).clip(MaterialTheme.shapes.small)
    if (image != null) Image(image, null, thumbnail, contentScale = ContentScale.Fit)
    else Image(painterResource(R.drawable.nwt_bike), null, thumbnail, contentScale = ContentScale.Fit)
}

private fun bikeConnection(model: DashboardModel) = t(when {
    model.demo -> R.string.bike_demo
    model.connection.state == LinkState.Live -> R.string.bike_connected
    model.connection.state == LinkState.Connecting || model.connection.state == LinkState.Reading -> R.string.connecting
    else -> R.string.bike_offline
})

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun BikeSettings(
    model: DashboardModel,
    modifier: Modifier,
    openConnection: () -> Unit,
    configureAutoRide: (Boolean) -> Unit,
) {
    val bike = model.activeBike
    val resolver = LocalContext.current.contentResolver
    var nameDraft by rememberSaveable(bike.id) { mutableStateOf<String?>(null) }
    var photoForBike by rememberSaveable { mutableStateOf<String?>(null) }
    var advanced by rememberSaveable(bike.id) { mutableStateOf(false) }
    var showBikes by rememberSaveable { mutableStateOf(false) }
    val choosePhoto = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.isSuccess) {
            photoForBike?.let { model.setBikePhoto(it, uri.toString()) }
        }
        photoForBike = null
    }
    SettingsColumn(modifier) {
        SettingsGroup {
            SettingsLink(t(R.string.bike_profiles), PhosphorIcons.Regular.Bicycle, bike.name) { showBikes = true }
            SettingsGroupDivider()
            SettingsLink(t(R.string.bike_connection), PhosphorIcons.Regular.Bluetooth, bikeConnection(model), openConnection)
            bike.controller?.let { controller ->
                SettingsGroupDivider()
                SettingsToggle(t(R.string.bike_auto_connect), controller.autoConnect, model::setBikeAutoConnect,
                    enabled = model.canSwitchBike)
                SettingsGroupDivider()
                SettingsToggle(t(R.string.auto_ride_title), bike.autoRide, configureAutoRide,
                    detail = t(when {
                        model.autoRidePairing -> R.string.connecting
                        !controller.autoConnect -> R.string.bike_auto_ride_needs_auto_connect
                        model.autoRideSetupFailed -> R.string.auto_ride_setup_failed
                        else -> R.string.auto_ride_summary
                    }),
                    enabled = model.canSwitchBike && (bike.autoRide || model.canConfigureAutoRide),
                )
            }
        }
        SettingsGroup {
            SettingsLink(t(R.string.bike_name), PhosphorIcons.Regular.Bicycle, bike.name.trim().takeIf(String::isNotEmpty)) {
                nameDraft = bike.name
            }
            SettingsGroupDivider()
            SettingsToggle(t(R.string.bike_show_photo), bike.showPhoto, model::setBikePhotoVisible)
            if (bike.showPhoto) {
                TextButton(onClick = { photoForBike = bike.id; choosePhoto.launch(arrayOf("image/*")) },
                    modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(t(R.string.bike_choose_photo))
                }
                if (bike.photoUri != null) {
                    TextButton(onClick = { model.setBikePhoto(bike.id, null) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Text(t(R.string.bike_reset_photo))
                    }
                }
            }
        }
        if (model.telemetry?.odometerMeters != null && !model.demo) {
            SettingsGroup {
                WidgetDisclosure(t(R.string.settings_advanced), advanced, { advanced = !advanced },
                    modifier = Modifier.padding(horizontal = 16.dp))
                if (advanced) ControllerOdometerEditor(model)
            }
        }
    }
    nameDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = { nameDraft = null },
            title = { Text(t(R.string.bike_name)) },
            text = { OutlinedTextField(draft, { nameDraft = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = draft.isNotBlank(), onClick = { model.renameBike(draft); nameDraft = null }) { Text(t(R.string.done)) }
            },
            dismissButton = { TextButton(onClick = { nameDraft = null }) { Text(t(R.string.cancel)) } },
        )
    }
    if (showBikes) ModalBottomSheet(onDismissRequest = { showBikes = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text(t(R.string.bike_profiles), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(12.dp))
            if (!model.canSwitchBike) Text(t(R.string.bike_profiles_switch_unavailable),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            model.bikes.profiles.forEach { profile ->
                ChoiceRow(profile.name.ifBlank { t(R.string.bike_tab) }, bike.id == profile.id,
                    enabled = model.canSwitchBike || bike.id == profile.id) {
                    model.selectBike(profile.id)
                    showBikes = false
                }
            }
            TextButton(enabled = model.canSwitchBike, onClick = { model.addBike(); showBikes = false },
                modifier = Modifier.padding(horizontal = 6.dp)) { Text(t(R.string.bike_add_profile)) }
        }
    }
}

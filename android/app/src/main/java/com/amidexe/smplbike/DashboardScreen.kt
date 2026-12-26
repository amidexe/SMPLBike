package com.amidexe.smplbike

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ArrowLeft
import com.adamglin.phosphoricons.regular.Bicycle
import com.adamglin.phosphoricons.regular.Bluetooth
import com.adamglin.phosphoricons.regular.CaretDown
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.Gear
import com.adamglin.phosphoricons.regular.Info
import com.adamglin.phosphoricons.regular.SlidersHorizontal

private enum class DashboardPage(private val titleRes: Int) {
    Bike(R.string.app_name), Training(R.string.bike_training_tab), Service(R.string.settings),
    BikeSetup(R.string.bike_settings), About(R.string.about_nwt), TrainingSettings(R.string.workout_settings),
    Home(R.string.all_instruments), Settings(R.string.settings_app), Ride(R.string.bike_ride_dashboard),
    VoiceSettings(R.string.ride_voice_settings), Summary(R.string.ride_summary), Modes(R.string.motor_settings), Battery(R.string.battery), MotorDetails(R.string.bike_diagnostics),
    ControllerService(R.string.controller_service), Encoder(R.string.encoder_calibration),
    MotorConfigImport(R.string.m600_config_import),
    Workout(R.string.workout_title), PulseZones(R.string.heart_rate_zones), GaugeZones(R.string.display_thresholds_2),
    Backup(R.string.backup_title);

    val title get() = t(titleRes)
}

private val servicePages = setOf(
    DashboardPage.ControllerService, DashboardPage.Modes, DashboardPage.Battery, DashboardPage.Encoder,
    DashboardPage.MotorConfigImport,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardApp(
    model: DashboardModel,
    bluetoothMessage: String?,
    openRideRequested: Boolean,
    appDark: Boolean,
    updateWindowAppearance: (dark: Boolean, boostBrightness: Boolean) -> Unit,
    onRideRequestHandled: () -> Unit,
    scan: (SensorProfile) -> Unit,
    connectKnownBike: () -> Unit,
    configureAutoRide: (Boolean) -> Unit,
    cancelScan: (SensorProfile) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(DashboardPage.Bike) }
    var workoutMode by rememberSaveable(model.demo) { mutableStateOf(WorkoutStartMode.Regular) }
    var showWorkoutStart by rememberSaveable(model.demo) { mutableStateOf(false) }
    var selectedWorkoutId by rememberSaveable(model.demo) { mutableStateOf<String?>(null) }
    val workoutListState = rememberLazyListState()
    val canStartWorkout = model.canStartWorkout
    LaunchedEffect(canStartWorkout) {
        if (!canStartWorkout) showWorkoutStart = false
    }
    val bike = model.activeBike
    var serviceUnlocked by remember { mutableStateOf(false) }
    var pinAction by remember { mutableStateOf<ServicePinAction?>(null) }
    var picker by rememberSaveable { mutableStateOf<SensorProfile?>(null) }
    var detailReturn by rememberSaveable { mutableStateOf(DashboardPage.Ride) }
    var rideReturn by rememberSaveable { mutableStateOf(DashboardPage.Bike) }
    var zonesReturn by rememberSaveable { mutableStateOf(DashboardPage.Ride) }
    var showProfileHelp by rememberSaveable { mutableStateOf(false) }
    var showRideFocus by rememberSaveable { mutableStateOf(false) }
    SideEffect {
        model.autoRideServiceScreenOpen = page in servicePages || page == DashboardPage.MotorDetails || page == DashboardPage.Backup
        model.liveRideReadingsVisible = page == DashboardPage.Ride || page == DashboardPage.MotorDetails ||
            page == DashboardPage.Summary || page == DashboardPage.Home
    }

    fun openPicker(profile: SensorProfile) {
        picker = profile
        if (profile != SensorProfile.Vesc ||
            !model.connection.state.hasVescSession && model.rememberedDevice(profile) == null
        ) scan(profile)
    }

    fun previousPage() {
        if (page == DashboardPage.ControllerService) serviceUnlocked = false
        if (page == DashboardPage.Workout) selectedWorkoutId = null
        if (page == DashboardPage.Ride) showRideFocus = false
        page = when (page) {
            DashboardPage.Bike, DashboardPage.Service, DashboardPage.Training -> DashboardPage.Bike
            DashboardPage.Ride -> rideReturn
            DashboardPage.About, DashboardPage.Settings, DashboardPage.TrainingSettings, DashboardPage.BikeSetup,
            DashboardPage.Home, DashboardPage.GaugeZones, DashboardPage.VoiceSettings, DashboardPage.Backup -> DashboardPage.Service
            DashboardPage.Summary -> detailReturn
            DashboardPage.MotorDetails -> DashboardPage.Service
            DashboardPage.Workout -> DashboardPage.Training
            DashboardPage.ControllerService -> DashboardPage.Service
            DashboardPage.Modes, DashboardPage.Battery, DashboardPage.Encoder,
            DashboardPage.MotorConfigImport -> DashboardPage.ControllerService
            DashboardPage.PulseZones -> zonesReturn
        }
    }

    val servicingMotor = model.encoderCalibrationBusy || model.m600ConfigStatus == M600ConfigStatus.Writing
    LaunchedEffect(openRideRequested, servicingMotor) {
        if (!openRideRequested || servicingMotor) return@LaunchedEffect
        picker?.let(cancelScan)
        picker = null
        pinAction = null
        showWorkoutStart = false
        if (page != DashboardPage.Ride) {
            rideReturn = DashboardPage.Bike
            page = DashboardPage.Ride
        }
        onRideRequestHandled()
    }
    LaunchedEffect(page, serviceUnlocked) {
        if (page in servicePages && !serviceUnlocked) {
            page = DashboardPage.Service
        }
    }

    fun openRide() {
        rideReturn = page
        page = DashboardPage.Ride
    }

    fun openZones() {
        zonesReturn = page
        page = DashboardPage.PulseZones
    }

    val rideHasReadings = model.demo || model.connection.state == LinkState.Live
    val isRidePage = page == DashboardPage.Ride
    val rideDark = model.rideDark
    SideEffect { updateWindowAppearance(if (isRidePage) rideDark else appDark, isRidePage && model.rideMaxBrightness) }

    val canGoBack = !servicingMotor && !(page == DashboardPage.Backup && model.backupBusy)
    BackHandler(page != DashboardPage.Bike) { if (canGoBack) previousPage() }
    val compactBar = page == DashboardPage.Bike || page == DashboardPage.Training ||
        page == DashboardPage.Service || page == DashboardPage.Workout ||
        page == DashboardPage.ControllerService
    val screen: @Composable () -> Unit = {
        Scaffold(
            topBar = {
                if (isRidePage) {
                    val status = model.displayWorkouts.active?.statusLabel() ?: t(R.string.ride_controls_title)
                    CenterAlignedTopAppBar(
                        title = {
                            Text(if (model.demo) "${t(R.string.bike_demo)} · $status" else status,
                                style = MaterialTheme.typography.titleMedium)
                        },
                        navigationIcon = {
                            IconButton(onClick = ::previousPage) {
                                Icon(PhosphorIcons.Regular.ArrowLeft, t(R.string.back))
                            }
                        },
                        actions = {
                            IconButton(onClick = { showRideFocus = true }) {
                                Icon(PhosphorIcons.Regular.SlidersHorizontal, t(R.string.ride_controls_open))
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                        expandedHeight = 48.dp,
                    )
                } else TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            if (page == DashboardPage.Bike) {
                                SmplBikeMark(appDark, Modifier.size(width = 31.dp, height = 23.dp))
                            }
                            Text(page.title, style = if (compactBar) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
                        }
                    },
                    colors = if (compactBar) {
                        TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                    } else {
                        TopAppBarDefaults.topAppBarColors()
                    },
                    expandedHeight = if (compactBar) 56.dp else 64.dp,
                    navigationIcon = {
                        if (page != DashboardPage.Bike) IconButton(onClick = ::previousPage, enabled = canGoBack) {
                            Icon(PhosphorIcons.Regular.ArrowLeft, contentDescription = t(R.string.back))
                        }
                    },
                    actions = {
                        if (model.demo && (page == DashboardPage.Bike || page == DashboardPage.Training)) {
                            Text(t(R.string.bike_demo), Modifier.padding(end = if (page == DashboardPage.Training) 16.dp else 0.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (page == DashboardPage.Bike) {
                            IconButton(onClick = { page = DashboardPage.Service }) {
                                Icon(PhosphorIcons.Regular.Gear, t(R.string.settings))
                            }
                        }
                        if (page == DashboardPage.Modes) {
                            IconButton(onClick = { showProfileHelp = true }) {
                                Icon(PhosphorIcons.Regular.Info, t(R.string.luna_profile_help))
                            }
                        }
                    },
                )
            },
        ) { insets ->
            val content = Modifier.padding(insets)
            when (page) {
                DashboardPage.Bike -> BikeHome(
                    model, bike, content,
                    openConnection = { openPicker(SensorProfile.Vesc) },
                    openRide = ::openRide,
                    openWorkouts = { page = DashboardPage.Training },
                )
                DashboardPage.Ride -> BikeRideDashboard(
                    model, content, showBikeReadings = rideHasReadings,
                    connect = { openPicker(SensorProfile.Vesc) },
                    startWorkout = {
                        if (model.offersPulseWorkout) showWorkoutStart = true else model.startWorkout()
                    },
                )
                DashboardPage.BikeSetup -> BikeSettings(
                    model, content, openConnection = { openPicker(SensorProfile.Vesc) }, configureAutoRide = configureAutoRide,
                )
                DashboardPage.Training -> WorkoutScreen(model, content.padding(horizontal = 12.dp), workoutListState,
                    openActiveWorkout = ::openRide) { id ->
                    selectedWorkoutId = id
                    page = DashboardPage.Workout
                }
                DashboardPage.TrainingSettings -> WorkoutSettings(
                    model, content, { openPicker(SensorProfile.HeartRate) }, ::openZones,
                )
                DashboardPage.Service -> SettingsMenu(
                    content, bike = { page = DashboardPage.BikeSetup }, service = { pinAction = ServicePinAction.Open },
                    workouts = { page = DashboardPage.TrainingSettings }, app = { page = DashboardPage.Settings },
                    diagnostics = {
                        detailReturn = DashboardPage.Service
                        page = DashboardPage.MotorDetails
                    },
                    about = { page = DashboardPage.About },
                    voice = { page = DashboardPage.VoiceSettings },
                    backup = { page = DashboardPage.Backup },
                )
                DashboardPage.Backup -> BackupScreen(model, content)
                DashboardPage.About -> AboutScreen(
                    dark = appDark,
                    modifier = content,
                )
                DashboardPage.Settings -> AppPreferences(model, content)
                DashboardPage.VoiceSettings -> RideVoicePreferencesScreen(model, content)
                DashboardPage.Summary -> RideSummaryScreen(model, content)
                DashboardPage.MotorDetails -> MotorReadingsScreen(model, content) {
                    detailReturn = DashboardPage.MotorDetails
                    page = DashboardPage.Summary
                }
                DashboardPage.ControllerService -> if (serviceUnlocked) {
                    ControllerServiceMenu(
                        content,
                        motor = { page = DashboardPage.Modes },
                        battery = { page = DashboardPage.Battery },
                        encoder = { page = DashboardPage.Encoder },
                        importConfig = { page = DashboardPage.MotorConfigImport },
                        changePin = { pinAction = ServicePinAction.Change },
                    )
                }
                DashboardPage.Modes -> {
                    if (serviceUnlocked) {
                        LaunchedEffect(model.connection.state) {
                            if (model.connection.state == LinkState.Live && model.controllerProfile == null) {
                                model.loadControllerProfile()
                            }
                        }
                        RideModesScreen(model, content)
                    }
                }
                DashboardPage.Battery -> {
                    if (serviceUnlocked) BatterySettingsScreen(model, content)
                }
                DashboardPage.Encoder -> if (serviceUnlocked) {
                    EncoderCalibrationScreen(model, content)
                }
                DashboardPage.MotorConfigImport -> if (serviceUnlocked) {
                    M600ConfigImportScreen(model, content) { page = DashboardPage.Encoder }
                }
                DashboardPage.Workout -> {
                    val workout = model.displayWorkouts.history.firstOrNull { it.id == selectedWorkoutId }
                    if (workout != null) StoredWorkoutDetail(model.displayWorkouts, workout.id, content)
                    else LaunchedEffect(Unit) { previousPage() }
                }
                DashboardPage.PulseZones -> PulseRangeScreen(
                    model.heartRateRange, model.displayPulse, content, initialRange = model.displayPulseRange,
                ) { range ->
                    model.selectHeartRateRange(range)
                    previousPage()
                }
                DashboardPage.Home, DashboardPage.GaugeZones ->
                    LaunchedEffect(Unit) { page = DashboardPage.Service }
            }
        }
        if (isRidePage && showRideFocus) RideFocusSheet(
            model = model, showReadings = rideHasReadings,
            dismiss = { showRideFocus = false },
        )
        if (isRidePage && canStartWorkout && showWorkoutStart) {
            WorkoutStartSheet(model, workoutMode, { workoutMode = it }, ::openZones) { showWorkoutStart = false }
        }
    }
    if (isRidePage) {
        MaterialExpressiveTheme(colorScheme = rideInstrumentColors(rideDark), content = screen)
    } else {
        screen()
    }

    if (showProfileHelp) RideProfileHelp { showProfileHelp = false }

    pinAction?.let { action ->
        ServicePinDialog(
            action, model::checkServicePin, { pinAction = null }, { pinAction = ServicePinAction.New },
        ) { pin ->
            pinAction = null
            when (action) {
                ServicePinAction.Open -> {
                    serviceUnlocked = true
                    page = DashboardPage.ControllerService
                }
                ServicePinAction.Change -> pinAction = ServicePinAction.New
                ServicePinAction.New -> model.changeServicePin(pin)
            }
        }
    }

    picker?.let { profile ->
        val connection = model.connectionFor(profile)
        val boundBike = bike.controller?.device
        ModalBottomSheet(onDismissRequest = { picker = null; cancelScan(profile) }) {
            if (profile == SensorProfile.Vesc && (boundBike != null || connection.state.hasVescSession)) {
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(bike.name.ifBlank { t(R.string.bike_tab) }, style = MaterialTheme.typography.titleMedium)
                    (boundBike ?: connection.device)?.let {
                        Text("${it.label?.takeIf(String::isNotBlank) ?: t(R.string.vesc_connection)} · …${it.address.takeLast(5)}",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    val message = bluetoothMessage ?: connection.message
                    if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
                    if (connection.state.hasVescSession) {
                        TextButton(onClick = {
                            model.disconnect(profile)
                            picker = null
                        }) { Text(t(R.string.disconnect)) }
                    } else {
                        TextButton(onClick = connectKnownBike) { Text(t(R.string.bike_connect_action)) }
                    }
                    if (boundBike != null && page == DashboardPage.BikeSetup && model.canSwitchBike) {
                        TextButton(onClick = { model.forgetBikeController(); picker = null }) {
                            Text(t(R.string.bike_forget_controller))
                        }
                    }
                }
            } else {
                val available = if (profile == SensorProfile.Vesc) connection.copy(
                    found = connection.found.filter { model.bikeCanUseController(it.address) },
                ) else connection
                DevicesSheet(profile, available, bluetoothMessage, { scan(profile) }) { selected ->
                    picker = null
                    if (profile == SensorProfile.HeartRate) model.selectPulseDevice(selected)
                    else model.connect(profile, selected)
                }
            }
        }
    }
}

private val LinkState.hasVescSession: Boolean
    get() = this == LinkState.Live || this == LinkState.Connecting || this == LinkState.Reading

@Composable
internal fun DashboardWidget(
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun WidgetDisclosure(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    summary: String? = null,
    modifier: Modifier = Modifier,
    minHeight: Dp = 48.dp,
    onHold: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = minHeight).combinedClickable(
            onClickLabel = if (expanded) t(R.string.collapse, title) else t(R.string.expand, title), onClick = onToggle,
            onLongClickLabel = if (onHold != null) t(R.string.workout_actions) else null, onLongClick = onHold,
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (expanded) PhosphorIcons.Regular.CaretDown else PhosphorIcons.Regular.CaretRight,
            contentDescription = null, modifier = Modifier.size(17.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        if (!expanded && summary != null) {
            Text(summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun ChoiceRow(label: String, selected: Boolean, enabled: Boolean = true, select: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = select)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun DevicesSheet(
    profile: SensorProfile,
    state: Connection,
    permissionMessage: String?,
    scan: () -> Unit,
    select: (NearbyDevice) -> Unit,
) {
    if (profile == SensorProfile.HeartRate) {
        PulseDevicesSheet(state, permissionMessage, scan, select)
        return
    }
    var showOtherDevices by rememberSaveable { mutableStateOf(false) }
    val suggested = state.found.filter(NearbyDevice::likelyVesc)
    val devices = if (showOtherDevices) state.found else suggested
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(t(R.string.find_vesc), style = MaterialTheme.typography.titleLarge)
        val message = permissionMessage ?: state.message
        if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
        if (state.state == LinkState.Scanning) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(t(R.string.looking_for_vesc_controllers))
            }
        } else {
            if (message == null && devices.isEmpty()) {
                Text(if (state.state == LinkState.Choosing) t(R.string.vesc_was_not_found_check_that_the)
                    else t(R.string.power_on_your_device_then_scan))
            }
            TextButton(onClick = scan) { Text(t(R.string.scan_again)) }
        }
        if (state.found.size > suggested.size) {
            TextButton(onClick = { showOtherDevices = !showOtherDevices }) {
                Text(if (showOtherDevices) t(R.string.hide_other_devices) else t(R.string.show_other_devices))
            }
        }
        for (device in devices) {
            Card(onClick = { select(device) }, modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text(device.displayName(profile)) },
                    supportingContent = { Text(if (device.advertisesService) "VESC UART" else "Bluetooth LE") },
                    leadingContent = { Icon(PhosphorIcons.Regular.Bluetooth, null) },
                )
            }
        }
    }
}

@Composable
private fun PulseDevicesSheet(
    state: Connection,
    permissionMessage: String?,
    scan: () -> Unit,
    select: (NearbyDevice) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
    ) {
        Text(t(R.string.choose_a_bluetooth_device), style = MaterialTheme.typography.titleLarge)
        val message = permissionMessage ?: state.message
        when {
            message != null -> Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            state.found.isEmpty() && state.state == LinkState.Scanning ->
                CircularProgressIndicator(Modifier.padding(top = 12.dp).size(20.dp), strokeWidth = 2.dp)
            state.found.isEmpty() -> Text(t(R.string.no_devices_found), modifier = Modifier.padding(top = 8.dp))
        }
        for (device in state.found) {
            ListItem(
                modifier = Modifier.clickable { select(device) },
                headlineContent = { Text(device.displayName(SensorProfile.HeartRate)) },
                leadingContent = { Icon(PhosphorIcons.Regular.Bluetooth, null) },
            )
        }
        if (state.state != LinkState.Scanning && (message != null || state.found.isEmpty())) {
            TextButton(onClick = scan) { Text(t(R.string.scan_again)) }
        }
    }
}

internal fun format(number: Double?, decimals: Int = 1): String {
    if (number == null) return "—"
    return NumberFormat.getNumberInstance(BuddyPresentation.language.locale).apply {
        minimumFractionDigits = decimals
        maximumFractionDigits = decimals
    }.format(number)
}

internal fun displayedUnit(unit: String): String {
    if (BuddyPresentation.units == BuddyUnits.Metric) return unit
    return when (unit) {
        t(R.string.unit_km_h) -> "mph"
        t(R.string.unit_km) -> "mi"
        t(R.string.unit_wh_km) -> "Wh/mi"
        "°C" -> "°F"
        else -> unit
    }
}

internal fun displayedNumber(number: Double?, unit: String): Double? = number?.let {
    val units = BuddyPresentation.units
    when (unit) {
        t(R.string.unit_km_h) -> units.speed(it)
        t(R.string.unit_km) -> units.distance(it)
        t(R.string.unit_wh_km) -> units.consumption(it)
        "°C" -> units.temperature(it)
        else -> it
    }
}

internal fun value(number: Double?, unit: String, decimals: Int = 1) =
    if (number == null) "—" else "${format(displayedNumber(number, unit), decimals)} ${displayedUnit(unit)}"

internal fun distance(meters: Double?, decimals: Int = 2) = value(meters?.div(1000), t(R.string.unit_km), decimals)

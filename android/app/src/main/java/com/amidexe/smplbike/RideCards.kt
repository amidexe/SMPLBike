package com.amidexe.smplbike

internal enum class RideDashboardTab(private val titleRes: Int) {
    Ride(R.string.ride), Motor(R.string.motor), Pulse(R.string.ride_effort);

    val title get() = t(titleRes)
}

internal enum class RideDashboardCard(private val titleRes: Int, val tab: RideDashboardTab, val gauge: GaugeMetric? = null) {
    Speed(R.string.speed, RideDashboardTab.Ride),
    Trip(R.string.ride, RideDashboardTab.Ride),
    Profiles(R.string.profile_on_this_phone, RideDashboardTab.Ride),
    Workout(R.string.workout_title, RideDashboardTab.Ride),
    Motor(GaugeMetric.Motor.titleRes, RideDashboardTab.Motor, GaugeMetric.Motor),
    Controller(GaugeMetric.Controller.titleRes, RideDashboardTab.Motor, GaugeMetric.Controller),
    Power(GaugeMetric.Power.titleRes, RideDashboardTab.Motor, GaugeMetric.Power),
    Pulse(R.string.heart_rate, RideDashboardTab.Pulse);

    val title get() = t(titleRes)
}

internal enum class BikeHomeCard(val titleRes: Int) {
    Bike(R.string.bike_tab), Dashboard(R.string.bike_ride_dashboard), Workout(R.string.bike_training_tab),
}

internal fun <T> moveDashboardCard(order: List<T>, card: T, step: Int): List<T> {
    val from = order.indexOf(card)
    val to = from + step
    if (from < 0 || to !in order.indices || from == to) return order
    return order.toMutableList().apply {
        removeAt(from)
        add(to, card)
    }
}

internal fun moveRideCard(
    order: List<RideDashboardCard>,
    card: RideDashboardCard,
    step: Int,
): List<RideDashboardCard> {
    val peers = order.filter { it.tab == card.tab }
    val reordered = moveDashboardCard(peers, card, step)
    if (peers == reordered) return order
    val replacements = reordered.iterator()
    return order.map { if (it.tab == card.tab) replacements.next() else it }
}

package com.amidexe.smplbike

import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

class BuddyApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    internal val dashboardModel by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[DashboardModel::class.java]
    }

    override fun onCreate() {
        super.onCreate()
        BuddyPresentation.initialize(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        BuddyPresentation.updateDeviceLanguage(newConfig.locales[0])
    }
}

internal enum class BuddyLanguage(val locale: Locale) {
    English(Locale.US), Russian(Locale.forLanguageTag("ru-RU"));

    companion object {
        fun resolve(savedName: String?, deviceLocale: Locale): BuddyLanguage =
            entries.firstOrNull { it.name == savedName }
                ?: if (deviceLocale.language == Russian.locale.language) Russian else English
    }
}

internal enum class BuddyUnits {
    Metric, US;

    fun speed(kmh: Double) = if (this == US) kmh / 1.609344 else kmh
    fun distance(km: Double) = if (this == US) km / 1.609344 else km
    fun consumption(whPerKm: Double) = if (this == US) whPerKm * 1.609344 else whPerKm
    fun temperature(celsius: Double) = if (this == US) celsius * 9 / 5 + 32 else celsius
    fun mass(kg: Double) = if (this == US) kg / 0.45359237 else kg
    fun kilograms(displayed: Double) = if (this == US) displayed * 0.45359237 else displayed
    fun celsius(displayed: Double) = if (this == US) (displayed - 32) * 5 / 9 else displayed
}

internal object BuddyPresentation {
    private lateinit var application: Application
    private val preferences get() = application.getSharedPreferences("presentation", 0)
    var language by mutableStateOf(BuddyLanguage.English)
        private set
    var units by mutableStateOf(BuddyUnits.Metric)
        private set
    private lateinit var english: Resources
    private lateinit var russian: Resources

    fun initialize(app: Application) {
        application = app
        english = resourcesFor(BuddyLanguage.English)
        russian = resourcesFor(BuddyLanguage.Russian)
        updateDeviceLanguage(app.resources.configuration.locales[0])
        units = BuddyUnits.entries.firstOrNull { it.name == preferences.getString("units", null) }
            ?: BuddyUnits.Metric
    }

    private fun resourcesFor(language: BuddyLanguage) = application.createConfigurationContext(
        Configuration(application.resources.configuration).apply { setLocale(language.locale) },
    ).resources

    fun updateDeviceLanguage(deviceLocale: Locale) {
        language = BuddyLanguage.resolve(preferences.getString("language", null), deviceLocale)
    }

    fun selectLanguage(value: BuddyLanguage) {
        language = value
        preferences.edit().putString("language", value.name).apply()
    }

    fun selectUnits(value: BuddyUnits) {
        units = value
        preferences.edit().putString("units", value.name).apply()
    }

    private val currentResources get() = if (language == BuddyLanguage.English) english else russian

    // MediaPlayer reads raw assets from a Context. Use the same locale override as the UI
    // without holding an Activity or allocating a new context for every dashboard refresh.
    val localizedContext get() = application.createConfigurationContext(currentResources.configuration)

    fun suggestedBikeNames(): List<String> = currentResources.getStringArray(R.array.bike_suggestions).asList()

    fun text(@StringRes id: Int, vararg args: Any?): String =
        if (args.isEmpty()) currentResources.getString(id) else currentResources.getString(id, *args)
}

internal fun PedalSignal?.unitText() =
    t(if (this == PedalSignal.AnalogMillivolts) R.string.unit_millivolts else R.string.workout_torque_counts)

internal fun PedalSignal?.titleText() =
    t(if (this == PedalSignal.AnalogMillivolts) R.string.analog_pedal_signal else R.string.workout_torque)

internal fun t(@StringRes id: Int, vararg args: Any?) = BuddyPresentation.text(id, *args)

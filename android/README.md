# SMPL Bike

**EN** · [RU](README.ru.md)

SMPL Bike connects an Android phone to a VESC e-bike and a Bluetooth heart rate sensor. Watch your effort as you change the level of assistance, review the ride as a workout and optionally share it with Google Health through Health Connect.

**Android 12+** · Bluetooth LE · Works offline · No account required

<p align="center">
  <img src="docs/home.png" width="30%" alt="Bike profile with battery charge and estimated range">
  <img src="docs/ride.png" width="30%" alt="Live speed, motor temperature, heart rate and estimated rider power">
  <img src="docs/graphs.png" width="30%" alt="Workout charts for rider power, cadence and heart rate">
</p>

The screenshots show **Settings → App → Demo ride**. Use it to explore the dashboard and charts without a bike.

## Connect a bike

1. Power on the controller and its VESC UART Bluetooth LE module. Disconnect any other app using that module.
2. Tap the connection row on the bike card and allow access to nearby devices.
3. Pick your module. Try **Show other devices** if it is missing from the suggested list.
4. Check the controller’s odometer, battery level and estimated range on the bike card. For a quick check without starting a workout, open **Settings → Diagnostics**. Look for an active controller fault, battery voltage and current, motor and controller temperatures and available sensor signals.

## Heart rate and Health Connect

### See your heart rate as you ride

1. Enable heart rate sharing on your chest strap, watch or fitness tracker if needed. The device must broadcast the [Bluetooth LE Heart Rate Service](https://www.bluetooth.com/specifications/specs/heart-rate-service-1-0/). [Google’s guide for Fitbit and Pixel Watch](https://support.google.com/googlehealth/answer/14236705?hl=en) explains how to start sharing on supported models.
2. In SMPL Bike open **Settings → Workout settings → Heart rate sensor**, select the device and wait for a live reading. You can set a **Heart rate target** in the same settings. The sensor sends your pulse directly to the phone, even with Health Connect turned off.
3. Tap **Start workout**. Choose **Regular workout** to record at your own pace or **Ride by heart rate** for a 12-minute plan. The plan includes a 2-minute warm-up, 8 minutes of steady effort and a 2-minute cool-down. During the steady section, the app compares your pulse with your target range. You choose the assist level.
4. Finish the workout and open the ride under **Workouts**. A heart rate plan adds **Time in zones** to the summary. Open **Charts** and touch a point to compare heart rate, cadence and estimated rider power at the same instant, where recorded.

### Save workouts to Google Health

SMPL Bike keeps a local workout log. Sharing is optional. [Health Connect](https://developer.android.com/health-and-fitness/health-connect/get-started) is built into Android 14 and later. On Android 12 or 13, install [Health Connect](https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata) first.

- **One workout.** Leave automatic sync off. Under **Workouts**, press and hold a saved ride, choose **Restore in Health Connect** and grant the requested permissions. This also works for a ride you have never shared.
- **Automatic sync.** In **Settings → Workout settings**, turn on **Health Connect** and allow access. This also sends earlier workouts in your log that have not yet been exported.
- **Google Health.** [Connect it to Health Connect](https://support.google.com/googlehealth/answer/14506680?hl=en) and grant read access to the data you want to see. Google Health imports workouts separately and may display only some of the recorded measurements.

SMPL Bike writes a cycling session with its start and end times. It adds outdoor distance, heart rate, cadence and estimated rider power when recorded. The power measurement represents the rider’s input at the pedals. Battery power and controller diagnostics stay in SMPL Bike.

## What can I measure?

| Reading | What you need |
| --- | --- |
| Speed, distance, battery voltage and temperature | A controller that reports VESC `COMM_GET_VALUES_SETUP`. The controller configuration affects speed and distance. |
| Heart rate | A Bluetooth LE sensor with the Heart Rate Service. |
| Cadence | Firmware that reports crank speed through the optional [VAP pedal data extension](app/src/main/java/com/amidexe/smplbike/RiderPedaling.kt). |
| Crank torque and rider power | Compatible pedal telemetry and a matching torque sensor calibration. The app estimates your contribution at the cranks separately from motor power. |

### Simple controllers and firmware

Start with the firmware already on the bike. Standard ride data and pedal data are separate. A missing pedal signal leaves gaps in the workout charts.

| Controller | Pedal data in SMPL Bike 0.9.113 |
| --- | --- |
| Simple M600 with compatible CAN telemetry | Cadence, sensor counts and, after matching calibration, an estimate of crank torque and rider power. |
| Simple M560 with experimental analogue telemetry | Cadence and the sensor voltage in mV. There is no validated conversion to Nm or watts. Tested with simulated Bluetooth data only. |

SMPL Bike recognizes the current `SMPL M600 0.2.1` name and earlier names for this version. No firmware update is needed for the name change. **Import controller settings** can write a compatible SMPL Bike backup to its matching controller. It does not import VESC Tool XML or install firmware. The app includes no firmware images or flasher. Never transfer an M600 configuration or torque calibration to an M560. Ask the board maintainer about compatibility before changing firmware with [VESC Tool](https://vesc-project.com/).

## Privacy and updates

- Your rides and bike profiles stay on the phone. You can enable Health Connect export separately. Android backup follows your system settings.
- The app uses Bluetooth to communicate with your devices and can show a notification during a ride. It requests no internet access and has no built-in updater.
- [Save and restore a ZIP backup](../downloads/README.md#move-your-data) when moving from another installation. Updating an existing installation requires the same package and signing certificate.
- The app starts in Russian on Russian-language phones and in English elsewhere. Choose another language under **Settings → App**. Turn on spoken cues under **Settings → Voice prompts**. All 11 prompts are stored offline in both languages and follow the selected app language. They are off by default.

## Build from source

Use JDK 17 and Android SDK Platform 37.1. Open the `android` directory in Android Studio or set `ANDROID_HOME` and run these commands from `android` on macOS or Linux.

```sh
./gradlew :app:test :app:lintRelease :app:assembleDebug :app:assembleRelease
```

Gradle downloads dependencies on the first build. Find the debug APK (`com.amidexe.smplbike.debug`) at `app/build/outputs/apk/debug/app-debug.apk`. The release build (`com.amidexe.smplbike`) produces `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign it with your own key before installation. A differently signed build cannot update the [published APK](../downloads/README.md) in place.

## Credits and license

SMPL Bike is an independent Android project. Thanks to the [VESC community](https://vesc-project.com/) for the [controller protocol](https://github.com/vedderb/bldc/blob/release_6_05/comm/commands.c) and to [TPEHAK for the Simple controller project](https://endless-sphere.com/sphere/threads/vesc-based-innotrace-m560-m600-simple-motor-controller.131503/).

The app source code is available under the [MIT License](LICENSE). [Geist](app/src/main/assets/licenses/Geist-OFL.txt) and [Phosphor](app/src/main/assets/licenses/Phosphor-MIT.txt) retain their own licenses. Controller firmware is maintained and licensed separately.

Voice recordings were synthesized with Google Gemini Leda. The [Phosphor icon library](https://github.com/adamglin0/phosphor-icon) uses MIT. AndroidX, Kotlin, kotlinx.coroutines, Guava and the Gradle Wrapper use the [Apache License 2.0](licenses/Apache-2.0.txt). Bundled components retain their respective notices.

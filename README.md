# SMPL Bike

**EN** · [RU](README.ru.md)

**An Android bike computer and workout recorder for VESC e-bikes.**

How hard did you work on that climb? With more motor assistance you can hold the same speed with less effort. SMPL Bike shows your heart rate alongside live readings from the bike so you can adjust the assistance to match your training goal.

Pair a **heart rate monitor, watch or fitness tracker** that broadcasts heart rate over Bluetooth LE. Record a ride on your phone, then share it with [Google Health](https://support.google.com/googlehealth/answer/14506680?hl=en) or other fitness apps through **Health Connect**. Share one workout or enable automatic sync, which also includes older rides you haven’t shared yet.

**Android 12+** · Bluetooth LE · Record rides offline without an account

[Download APK 0.9.113](downloads/README.md) · [Move your workouts](downloads/README.md#move-your-data) · [Set up heart rate and sync](android/README.md#heart-rate-and-health-connect) · [Compare firmware](firmware/README.md) · [Browse settings](settings/README.md)

<p align="center">
  <img src="android/docs/home.png" width="30%" alt="Bike profile with battery level and estimated range">
  <img src="android/docs/ride.png" width="30%" alt="Ride dashboard with speed, heart rate and temperature">
  <img src="android/docs/graphs.png" width="30%" alt="Saved workout with cadence and rider power charts">
</p>

## From a bike check to a workout

1. **Check the bike.** [Connect to the controller](android/README.md#connect-a-bike) to see its odometer, battery charge and estimated range without starting a workout. Open **Settings → Diagnostics** for voltage, current, motor and controller temperatures, sensor readings and any active fault code.
2. **Ride by heart rate.** Set your target range in **Settings → Workout settings**. Start a regular workout or choose **Ride by heart rate**. Follow your pulse, speed and battery level on the same screen.
3. **Review the climb.** See how long you spent in each heart rate zone during a guided ride. Open the saved workout, select **Charts** and touch a point to compare heart rate, cadence and estimated rider power at that moment. Cadence requires pedal telemetry. Rider power also requires a calibrated torque sensor.

**What goes into Health Connect?** With your permission, SMPL Bike shares the cycling session along with any recorded outdoor distance, heart rate, cadence and estimated power at the pedals. Those watts represent your contribution. The controller’s electrical readings stay in SMPL Bike.

The screenshots show a simulated ride. To explore the app without a bike, open **Settings → App → Demo ride**.

## Do I need to update the firmware?

Start with the firmware already on your bike. A compatible VESC controller can supply the standard readings, and the heart rate sensor connects directly to the phone. Extra pedal data may require a different build. **SMPL Bike 0.9.113 does not flash controllers.** Use [VESC Tool](https://vesc-project.com/) for compatible firmware updates after backing up Motor and App settings.

**Using your own VESC firmware?** [Check for pedal data and add a read-only VAP 1 reply](firmware/telemetry/README.md). The guide includes a small C example, sample packets and a test you can run without a controller. You keep your existing motor control and board identity.

## Choose a controller

The firmware below is for **Simple STM32 replacement controllers**. The motor name alone cannot identify a compatible board. Never use these files on a factory Bafang controller.

| Simple setup | Original Simple images | Modified build | Settings |
| --- | --- | --- | --- |
| M600, CAN torque sensor | [M600 / M500, VESC 6.06](firmware/original/M600/README.md) | [SMPL M600 0.2.1](firmware/modified/M600/0.2.1/) · cadence, sensor counts and calibrated rider power estimates | [36 V / 10S reference](settings/M600/36V-10S/README.md) |
| M560, analogue torque sensor | [M560 / M510, VESC 6.05](firmware/original/M560/README.md) | [SMPL M560 0.1.0, bench only](firmware/modified/M560/0.1.0/) · cadence and sensor voltage in mV | [Model notes](settings/M560/README.md) |

**The M560 build has not run on a physical board.** Its voltage cannot be interpreted as M600 torque. No M560 torque or power estimate is enabled. M500 and M510 are names on the original files only.

## What's in this snapshot?

- [Android 0.9.113](android/README.md) includes source, tests and offline voice prompts. The app uses Russian on Russian-language phones and defaults to English elsewhere. The APK requests no internet access and has no automatic updater.
- [Firmware](firmware/README.md) includes links to the original Simple release, checksums, M560 and M600 patches, M600 bootloader changes and build instructions. Firmware binaries are available only from their respective authors or by building locally.
- [Settings](settings/README.md) includes partial VESC Tool XML files and a field-by-field CSV. Keep a backup of your own motor and application settings.
- [Verification](docs/verification.md) describes the software and bench tests, their limits and the [file checksums](SHA256SUMS).

## Credits and licenses

Thanks to [TPEHAK for Simple](https://endless-sphere.com/sphere/threads/vesc-based-innotrace-m560-m600-simple-motor-controller.131503/) and to the [VESC community](https://vesc-project.com/). SMPL Bike is an independent project. The Android app code uses the [MIT License](android/LICENSE). [Firmware licensing](firmware/README.md#sources-and-licenses) and the original notices for third-party components apply separately.

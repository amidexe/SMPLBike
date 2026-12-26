# Verification · 26 December 2026

[Home](../README.md) · **EN** · [RU](verification.ru.md)

## SMPL M600 0.2.1

The name returned by `COMM_FW_VERSION` now starts with `SMPL M600`. The version remains 0.2.1. A byte comparison against the earlier 524,280-byte image found exactly nine changed bytes, all in this name. The program instructions, hardware identity and configuration area matched. The new image passed nine CAN telemetry cases and a clean rebuild from the [Release #2 sources and patches](../firmware/sources/README.md).

The earlier 0.2.1 image was read back from two physical boards. The renamed image has only been checked in software. **No reflash is needed for existing 0.2.1 installations.**

## Android 0.9.113

- All 132 tests passed in both debug and release configurations for the [Android source](../android/). The profile importer accepts the current name and three earlier names for version 0.2.1, with the original hardware, firmware and controller checks. It rejected similar names, mismatched versions and an M560 board before any write.
- The [signed APK](../downloads/README.md) installed, launched and recorded a demo ride on clean Android 12 and Android 17 emulators. Instrumentation on both versions covered interrupted recording recovery, ZIP merge, rollback on a damaged archive and selecting 11 recorded cues in each language.
- Installed 0.9.113 alongside 0.9.112 on Android 17. The file picker transferred a ZIP with two synthetic bikes and two workouts. Exporting from the new app reproduced both 36 V and 48 V profiles, the portable settings, export flags and both records with heart rate, cadence and power. The only addition was a default value for a disabled pulse alert. A repeat import skipped both records. Reinstalling the same signed APK retained the history.
- Granted write permissions in the Android 17 system Health Connect provider and sent an imported 2.13 km ride. The app read it back and recognized the existing copy on a repeat check. Sync to a Google Health account and physical phone behavior remain untested.
- APK signature, alignment and permissions passed inspection. The APK contains no controller firmware and requests no internet or app installation permissions. Android Lint reported zero errors, 174 warnings and three hints. Unused resources accounted for 127 warnings.
- The earlier BLE test below applies to the unchanged M560 image and pedal decoder. Diagnostics showed **1,256 mV** and **60 rpm**. The emulator recorded a 20-second cadence-only workout without estimating watts. The device was simulated. No physical M560 was connected.

<p align="center">
  <img src="m560-diag.png" width="32%" alt="Emulated analogue sensor showing 1256 mV and 60 rpm">
  <img src="m560-charts.png" width="32%" alt="Cadence-only workout recorded from a simulated Bluetooth device">
</p>

## Resource comparison

The 0.9.112 distribution APK and 0.9.113 release were each installed fresh three times on the same 1080 × 2400 ARM64 Android 17 emulator. Each run launched the app, enabled demo mode, opened the current workout and displayed the dashboard for 60 seconds. Values are medians across the three runs, except for sampled peaks, which are maxima across all runs.

| Measurement | 0.9.112 | 0.9.113 |
| --- | ---: | ---: |
| Full APK download, bytes | 47,308,151 | 4,359,802 |
| Installed after launch, KiB | 47,152 | 4,536 |
| Installed during recording, KiB | 48,124 | 4,956 |
| Cold start, ms | 174 | 164 |
| Process CPU time in 60 s, ms | 2,850 | 2,200 |
| Idle PSS, KiB | 47,172 | 25,534 |
| Sustained PSS, KiB | 52,934.5 | 29,605.5 |
| Peak sampled PSS, KiB | 58,711 | 30,138 |
| Idle RSS, KiB | 176,500 | 154,504 |
| Sustained RSS, KiB | 187,000 | 163,540 |
| Peak sampled RSS, KiB | 192,424 | 164,516 |
| Frame time, 95th percentile, ms | 34 | 32 |

Installed sizes include the package and app data on the emulator. One app process was measured at idle and every five seconds on the dashboard. PSS apportions shared pages between processes, while RSS counts each resident page in full. Short peaks between samples may be missed.

The emulator flagged most frames in both builds as late. Smoothness needs a physical phone check. Energy use, other system processes, incremental update traffic and real Bluetooth latency were outside these measurements. GitHub serves the complete APK for each release.

## Other firmware and settings

- Both [original Simple images](../firmware/README.md#original-simple-images) matched Release #2. The M560, M600 and loader builds matched their reference images byte for byte. All 24 analogue and nine CAN host cases passed, as did the [VAP 1 example](../firmware/telemetry/README.md) with 13 replies. Five build failure cases stopped without writing an output. No motor was driven during verification.
- The [M560 model settings](../settings/M560/README.md) and 368-byte application configuration were checked against the source baseline. Ride performance, sensor calibration and update compatibility remain unverified on this model.
- The EEPROM-preserving loader was previously tested on a spare M600. The [36 V reference](../settings/M600/36V-10S/README.md) matches 26 fields across two settings snapshots. The partial XML files have not been tested by writing them to a live controller.

To check the downloaded files from the repository root, use `shasum -a 256 -c SHA256SUMS` on macOS or `sha256sum -c SHA256SUMS` on Linux.

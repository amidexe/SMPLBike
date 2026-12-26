# Simple controller firmware

[SMPL Bike](../README.md) · **EN** · [RU](README.ru.md)

**For Simple STM32 replacement boards only.** Check the exact PCB revision, torque sensor and battery configuration. Factory Bafang controllers use different hardware. Both reference files can identify themselves as `LUNA_M600_V2_Rev5`, including the M560. Never select a binary from this string alone.

[Release #2, 24 October 2026](https://endless-sphere.com/sphere/threads/vesc-based-innotrace-m560-m600-simple-motor-controller.131503/post-1900105) is the upstream release used here. **Both modified builds start with the same VESC 6.06 sources supplied in that release.** See the [source comparison](sources/README.md) for the M600 CAN changes.

## Integrate your own firmware

[Pedal data for SMPL Bike](telemetry/README.md) explains how to check for an existing reply and expose cadence and a torque sensor reading from your firmware. The small [C example](telemetry/vap1.h) only handles VAP 1. The complete Simple patches below also contain board-specific changes.

## Original Simple images

| Author's file | Firmware | Sensor |
| --- | --- | --- |
| [M560 / M510 · 2026-10-21](original/M560/README.md) | VESC 6.05 | Analogue |
| [M600 / M500 · 2026-10-20](original/M600/README.md) | VESC 6.06 | CAN |

Each link gives the original filename and SHA-256 for [TPEHAK’s upstream archive](https://drive.google.com/file/d/1RtRNm4W3eSnAcOIZzo4BEAhydioaeqjV/view). The original M560 binary reports **6.05**, while the analogue source tree is **6.06**. An exact rebuild of either original image from the available sources has yet to be established.

## Modified firmware

| Target | Source and changes | Evidence and limits |
| --- | --- | --- |
| [SMPL M600 0.2.1](modified/M600/0.2.1/) | [Release #2](sources/README.md) + [CAN](modified/M600/0.2.1/M600-CAN.patch) + [0.2.1](modified/M600/0.2.1/M600-0.2.1.patch) | `SMPL-M600-0.2.1.bin` reports `SMPL M600 0.2.1`. It uses the CAN torque path, reports cadence and raw torque counts, and supports live PAS adjustments via VAP 2. The earlier 0.2.1 image was read back on two boards. The renamed image differs only in its name and has been verified offline. |
| [SMPL M560 0.1.0, bench only](modified/M560/0.1.0/) | [Analogue 6.06, 2026-09-02](sources/README.md) + [patch](modified/M560/0.1.0/M560-0.1.0.patch) | Experimental `SMPL_M560_Rev5`, with a read-only VAP 1 extension for cadence and ADC2 voltage. [Model defaults](../settings/M560/README.md) differ from M600. **No board, motor, sensor calibration or update test on M560.** |
| [M600 EEPROM-preserving bootloader 0.1.0](bootloader/M600/0.1.0/) | [BLDC bootloader](sources/README.md) + [patch](bootloader/M600/0.1.0/loader.patch) | Skips flash sectors 1 and 2 during erase and write. Settings retention across a Bluetooth update was checked on a spare M600 board. M560 compatibility is unknown. |

**Already running M600 0.2.1?** No reflash is needed for the name change. Use SMPL Bike 0.9.113 to recognize both names. Only the nine bytes of the name prefix changed. The hardware ID, CAN interface, control code and configuration layout are unchanged.

## Protect your configuration

- Neither ordinary Bluetooth telemetry nor a first trial of the app requires installing this bootloader. SMPL Bike does not transfer firmware. A controller update depends on the existing firmware, bootloader, file format and transport.
- A raw BIN can replace both motor and application settings. The modified images are build artifacts with gaps in the configuration area. They are **not full backups or packaged Bluetooth updates**. Never use a raw image as a backup of your board.
- Save and verify separate Motor and App backups before any change. An update that preserves flash still cannot convert incompatible layouts. The M560 6.05 motor configuration is 700 bytes and the 6.06 one is 716 bytes. Do not copy calibration between motors.
- Confirm the exact board and a recovery procedure with the board maintainer. Check battery and BMS limits, sensor type, encoder alignment and the brake and throttle inputs before applying power to the drive. The [36 V example](../settings/M600/36V-10S/README.md) is specific to one M600 setup.

## Reproduce the three modified binaries

Use Python 3.10+, Git, GNU Make, a host C compiler and **GNU Arm Embedded 7-2018-q2-update** with GCC 7.3.1 and matching binutils. Add the toolchain's `bin` directory to `PATH`. Obtain the [source archives](sources/README.md). Replace `/path/to/archives` with the directory holding the ZIP files and run these commands from the repository root.

```sh
python3 firmware/build.py all --source-dir /path/to/archives
python3 firmware/build.py m600 --source-dir /path/to/archives --output ./verified-m600
```

The first command verifies all three builds in temporary directories. The second saves one verified M600 build in a new directory. Choose `m560`, `m600` or `loader` for an individual target. The script verifies each selected input by SHA-256, applies the patches and runs the [analogue](modified/M560/0.1.0/test_m560.py) or [CAN](modified/M600/0.2.1/test_m600.py) host tests for motor targets. It writes output only after every requested build matches the reference digests. It never connects to a controller.

| Target | Output file | SHA-256 |
| --- | --- | --- |
| `m560` | `SMPL-M560-0.1.0-bench.bin` | `2ee60b7d11a37c25fb2cdf3cb6d36febe8585a604c9a3141cfe91aa52a32dfa9` |
| `m600` | `SMPL-M600-0.2.1.bin` | `09cf3d7fac8866326c5a93e4b56e439184e4d65d9d3e76a1320c4b986ac8df64` |
| `loader` | `M600-eeprom-loader-0.1.0.bin` | `30c77736829a6753a0fd9942ef2ce76a97ea300ffddffc6666d8032e1d531bec` |

[Verification results and limits](../docs/verification.md)

## Sources and licenses

Both motor builds use the upstream `luna_m600_Rev5` target. The torque paths, settings and hardware identities differ. The loader uses [vedderb/bldc-bootloader at 2cdb1675](https://github.com/vedderb/bldc-bootloader/tree/2cdb1675d11447715bef6daad17fdf541344f37e).

The changes to VESC and its bootloader are available under the [GNU GPL v3](COPYING) or later. The Android app's MIT license applies separately. This repository omits upstream archives and firmware binaries. Components in the upstream archives carry their own redistribution terms.

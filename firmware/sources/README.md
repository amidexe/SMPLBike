# Source provenance

[Controller guide](../README.md) · **EN** · [RU](README.ru.md)

1. [TPEHAK published Release #2](https://endless-sphere.com/sphere/threads/vesc-based-innotrace-m560-m600-simple-motor-controller.131503/post-1900105) on 24 October 2026. Download the [Simple archive](https://drive.google.com/file/d/1RtRNm4W3eSnAcOIZzo4BEAhydioaeqjV/view). Copy `Firmware/bldc-release_6_06_(2026-09-02).zip` from the archive to a separate directory. Keep this inner ZIP intact. Both motor builds use it.
2. For the loader, download the [vedderb/bldc-bootloader ZIP](https://codeload.github.com/vedderb/bldc-bootloader/zip/2cdb1675d11447715bef6daad17fdf541344f37e). Save it in the same directory as `bldc-bootloader-2cdb1675d11447715bef6daad17fdf541344f37e.zip`.
3. Pass the directory to the [build command](../README.md#reproduce-the-three-modified-binaries) with `--source-dir`. A single target needs only its own archive. The build runs offline.

The script reads only the inputs listed in the [Simple](simple.sha256) and [bootloader](bootloader.sha256) manifests. It checks SHA-256 for each of the 1,440 and 1,489 selected files respectively. The manifests omit unrelated drivers for other microcontrollers. A GitHub ZIP may be repacked while its files stay identical.

## Build variants

- **M560** uses the common archive and the [analogue patch](../modified/M560/0.1.0/M560-0.1.0.patch). It adds pedal telemetry, a distinct board identity and five model defaults. It does not convert the original 6.05 image.
- **M600** starts with that same archive. The author's 6.06 CAN PAS tree from 26 March shares 1,441 of 1,444 files in the original comparison byte for byte. The [CAN patch](../modified/M600/0.2.1/M600-CAN.patch) restores the CAN torque getter in `hw_luna_m600_core.c` and the ADC brake path in `app_adc.c`. The three hardware limit macros in `hw_luna_m600.h` follow the October M600 image. The [0.2.1 patch](../modified/M600/0.2.1/M600-0.2.1.patch) adds the app protocol and PAS adjustments separately.
- **Bootloader** uses its own [sector preservation patch](../bootloader/M600/0.1.0/loader.patch).

The M600 source comparison covered CAN, PAS, ADC, display and current limits. An exact rebuild of the entire original binary remains unverified. The original [M560](../original/M560/README.md) motor configuration occupies 700 bytes and the [CAN M600](../original/M600/README.md) one 716 bytes. This guide excludes the M600 variant with an M620 sensor.

## Original input fingerprints

| Original archive | SHA-256 |
| --- | --- |
| Simple Release #2, 2026-10-24, 7z | `a94d85b26faa6b7ffcbdd2d2a6334f03923d8e09b58a58efc06e9c395747424f` |
| `bldc-release_6_06_(2026-09-02).zip` | `7dab9c290e48ad7ee3967c32b11d32d5222363a715b9ae0ee46bbbae43ee9473` |
| `bldc-release_6_06_Bafang CAN PAS (2026-03-26).zip` | `e59f0a7d8ab44f25aef840cec7943f1ec4d220b2ae47e8c983ba13801d1ef806` |
| `bldc-bootloader-2cdb1675d11447715bef6daad17fdf541344f37e.zip` | `0fd8a85fba918438117b023e68bda2ad39e8f50469625b38eee4f42bab7cd650` |

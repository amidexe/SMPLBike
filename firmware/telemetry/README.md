# Add pedal data to your VESC firmware

[SMPL Bike](../../README.md) · [Firmware](../README.md) · **EN** · [RU](README.ru.md)

**For SMPL Bike 0.9.113.** Keep your existing VESC telemetry. If your firmware already measures crank speed and a supported torque sensor signal, expose those two readings in a ten-byte response to **VAP 1**. The app asks for them over the same Bluetooth link it uses for speed and battery data.

Heart rate comes directly from a Bluetooth sensor. The phone records the workout and handles Health Connect. Both work without the pedal extension. VAP 1 carries only the sensor reading and crank cadence.

## Check what already works

1. If your fork uses custom commands, first check what it does with `77 56 41 50 01`. Use a test setup with the drive disabled. Open **Settings → Diagnostics** with demo mode off and confirm that battery voltage updates. SMPL Bike needs a valid `COMM_GET_VALUES_SETUP` response (47, `0x2F`) before it polls for extra readings.
2. Watch **Cadence** and **Torque sensor signal**. A current signal and a cadence that follows the cranks indicate that the interface already works. A stale signal means the firmware answered but the sample is unavailable. A missing reading alone cannot identify the cause.
3. If you have a protocol trace, look for the five-byte request below and a matching ten-byte reply. With working basic telemetry but no reply, inspect your command handler and UART bridge. Keep the standard response intact. Appending fields to command 47 will not populate the pedal charts.

For example, the original [Simple M600/M500 image](../original/M600/README.md) (VESC 6.06) had an internal cadence reading. We observed no VAP 1 reply on the original M600 setup. Both original Simple images can report `LUNA_M600_V2_Rev5`, including the M560 on 6.05. **Identify support by the reply.** A firmware name, bootloader or settings file cannot add this response.

The [Android Bluetooth client](../../android/app/src/main/java/com/amidexe/smplbike/BluetoothTelemetryClient.kt) uses the VESC UART bridge it already has. With basic readings working, no new BLE service is needed. During diagnostics, the app may wait up to about 15 seconds before probing again when it has not received a reply.

## Integrate the read-only handler

1. Check that command 119 is `COMM_CUSTOM_HW_DATA` in your fork and that the exact request below is free. Copy [vap1.h](vap1.h) alongside `comm/commands.c` and add `#include "vap1.h"`. The header has no hardware dependencies.
2. Define `static struct smpl_vap1_sample board_pedals(void)` in the same file before the command handler. This is the one function you supply. Return a consistent snapshot of **crank** cadence and the matching sensor value. Use the existing sensor path. Avoid waiting for a new frame inside the command handler.
3. Inside the existing [`case COMM_CUSTOM_HW_DATA:`](https://github.com/vedderb/bldc/blob/release_6_06/comm/commands.c#L778-L782), insert the following block **before** the existing callback. Keep the rest of the case. VESC has already consumed byte `77`, so `len` is 4 and `data` begins with `56`. The final `01` is a binary byte.

```c
if (smpl_vap1_requested(data, len)) {
    uint8_t reply[SMPL_VAP1_REPLY_SIZE];
    const unsigned int n = smpl_vap1_encode(reply, board_pedals());
    if (n != 0) {
        reply_func(reply, n);
    }
    break;
}
```

The example replies once through the original transport. Other messages continue through your existing handler. Keep `VAP 2` separate. It concerns assist control and is unnecessary for reading pedals. Do not copy motor limits, brake logic, sensor configuration or an entire Simple patch into a different controller for this feature.

### Choose the sensor source

**Simple M600, CAN.** The [M600 patch](../modified/M600/0.2.1/M600-0.2.1.patch) shows the original integration. Look for `case LUNA_TORQUE_SENSOR_ID`, the `vap_*` sample fields and `luna_smpl_pedals`. The existing four-byte CAN message `0x01F83100` carries raw counts in bytes 0–1 (low byte first) and cadence in byte 2 (whole crank rpm). The patch snapshots both together and marks the sample unavailable before the first frame or when it is older than 500 ms. This timeout belongs to that sensor.

If you already have this getter, use the following adapter.

```c
static struct smpl_vap1_sample board_pedals(void) {
    uint16_t counts = 0, centi_rpm = 0;
    const bool fresh = luna_smpl_pedals(&counts, &centi_rpm) != 0;
    return (struct smpl_vap1_sample){
        .source = SMPL_VAP1_CAN_COUNTS,
        .fresh = fresh,
        .raw = counts,
        .centi_rpm = centi_rpm
    };
}
```

The getter already returns hundredths of an rpm. Scale a whole-rpm source only once. The SMPL M600 build already handles VAP 1. Do not add a second handler there.

**Simple M560, analogue.** Set `source = SMPL_VAP1_ADC2_MV`. The [M560 example](../modified/M560/0.1.0/M560-0.1.0.patch) reads `app_adc_get_voltage2()` and `app_pas_get_pedal_rpm()` when `APP_ADC_PAS` is active and PAS is running. It checks the readings before converting volts to millivolts and crank rpm to hundredths, rounding to the nearest integer. Only mark usable readings fresh. This example has been checked in software. The analogue hardware has not been validated.

**Other sensors.** Choose a format only if its meaning matches your data. Version 1 has one availability bit for both readings and no independent cadence-only or direct watt format. If the torque input is missing, do not invent a value. A different sensor scale needs its own calibration support before the app can estimate rider power.

## Packet format

All byte strings are hexadecimal. Offsets start at the command byte of the VESC payload.

| Message | VESC payload | Interpretation |
| --- | --- | --- |
| Request | `77 56 41 50 01` | Command 119, ASCII VAP, version 1 |
| CAN | `77 56 41 50 01 01 05 FE 1B BC` | 1,534 counts, 71 rpm |
| Stopped | `77 56 41 50 01 01 02 EE 00 00` | Fresh, 750 counts, 0 rpm |
| Missing CAN | `77 56 41 50 01 00 00 00 00 00` | No current sample |
| ADC2 | `77 56 41 50 01 81 03 20 17 89` | 800 mV, 60.25 rpm |
| Missing ADC2 | `77 56 41 50 01 80 00 00 00 00` | No current sample |

| Reply bytes | Meaning |
| --- | --- |
| 0–4 | Copy the request payload exactly. |
| 5 | Bit 0 marks a fresh pair. Bit 7 selects ADC2 millivolts. Bits 1–6 must be zero. Values are `00`, `01`, `80` or `81`. |
| 6–7 | Unsigned 16-bit, high byte first. Raw M600-compatible counts or 0–3,300 mV. |
| 8–9 | Signed 16-bit, high byte first. Crank rpm × 100, from −25,000 to +25,000. |

Clear bit 0 and zero both fields when the sample is unavailable. A stationary crank with valid sensor data keeps bit 0 set. The app records gaps for unavailable samples and treats reverse cadence as zero forward rpm. It estimates torque and rider power only for compatible CAN counts with the matching calibration enabled for the connected device. The analogue path never produces estimated watts in this version.

**Cadence works but power is blank?** Check the signal type first. For compatible CAN hardware, **Settings → Workout settings → Power calibration** enables the stored scale for the connected Bluetooth device. Changing a sensor or moving a Bluetooth module to a different bike requires checking that calibration again.

## Check the bytes without a bike

From the repository root, build and run the [host test](test_vap1.c). It checks the request, unrelated messages, missing data, range limits and 13 reply examples. It has no connection to a controller.

```sh
build=$(mktemp -d) &&
cc -std=c99 -Wall -Wextra -Werror firmware/telemetry/test_vap1.c -o "$build/test_vap1" &&
"$build/test_vap1"
```

For a UART or BLE capture, these are the complete short VESC frames for the request, CAN example and ADC2 example, respectively.

```text
02 05 77 56 41 50 01 1C F3 03
02 0A 77 56 41 50 01 01 05 FE 1B BC DC 79 03
02 0A 77 56 41 50 01 81 03 20 17 89 84 3E 03
```

[VESC framing](https://github.com/vedderb/bldc/blob/release_6_06/comm/packet.c#L41-L74) adds `02`, the payload length, CRC16 of the payload (polynomial `0x1021`, initial value 0, high byte first) and `03`. Pass only the ten-byte payload to `reply_func`. The VESC transport adds this framing once.

Compare against the Android [frame decoder](../../android/app/src/main/java/com/amidexe/smplbike/VescProtocol.kt), [PedalWire and power estimator](../../android/app/src/main/java/com/amidexe/smplbike/RiderPedaling.kt) and [polling logic](../../android/app/src/main/java/com/amidexe/smplbike/DashboardModel.kt). The included C test verifies the message format. Validate real sensor units, freshness and calibration independently on your hardware.

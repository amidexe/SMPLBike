# Simple M600 · 36 V / 10S

[All settings](../../README.md) · **EN** · [RU](README.ru.md)

**Reference for a configured M600 with a stock CAN torque sensor, Simple board, VESC 6.06 and 10S lithium-ion battery.** These 26 fields match two saved configurations from a working bike. The partial XML files have not been written to a controller as a set. Use the [CSV](settings.csv) to compare individual values before changing anything.

| VESC Tool section | File | Selected values |
| --- | --- | --- |
| Motor | [36 V limits](Motor-36V-10S.xml) | Motor +50 / −20 A, battery +25 / 0 A, cutoff starts at 34 V and ends at 31 V, 10 series cells. |
| App | [CAN and PAS](App-CAN-PAS.xml) | 250 kbit/s, ADC + PAS, torque mode, scaling 0.90, 48 magnets, 10–120 rpm, ramps 0.30 / 0.19 s, 500 Hz. |
| Motor · optional | [Custom NTC 10 kΩ](Motor-NTC-10k.xml) | 10 kΩ at 25 °C, β 3950 K. Only for a verified matching sensor. Checked near ambient temperature. High-temperature accuracy is unknown. |

**Before using these values**

1. Read and save the complete Motor and App configurations of the actual controller. Verify the motor, battery chemistry, pack voltage, BMS discharge and charge limits, sensor wiring and throttle setup.
2. Review one file at a time against the configuration you just read. [VESC Tool’s XML reader](https://github.com/vedderb/vesc_tool/blob/b1211a3cfd6fb1ed1e2580baf6ee9770ae2a7c52/configparams.cpp#L1049) processes fields present in the file. A subsequent write can send the whole configuration. If anything unexpected changes, stop and reload your backup.
3. Keep your own encoder offset, FOC parameters, throttle thresholds, wheel size, capacity and pairing. A display can change current scaling with the assist level. No fixed scale for that setting is included.

Do not apply these files to an M560, to a different battery, or to an M600 with a replacement analogue torque sensor. The optional NTC example differs from the original M600 temperature sensor recommendation. An incorrect type can give a plausible but wrong temperature.

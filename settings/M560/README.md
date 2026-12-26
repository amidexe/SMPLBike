# Simple M560 · analogue

[All settings](../README.md) · **EN** · [RU](README.ru.md)

The [original M560 image](../../firmware/original/M560/README.md) from Simple Release #2 includes its own motor and application settings. A separate preset from another bike is unnecessary. The original reports VESC 6.05. The [bench build](../../firmware/modified/M560/0.1.0/) uses the supplied 6.06 source tree.

| Model reference | Value |
| --- | --- |
| Motor poles / encoder ratio | 10 / 5 |
| Temperature sensor | Custom NTC, 20 kΩ at 25 °C, β 3950 K |
| Pedal input | Analogue ADC2, ADC + PAS |

The bench build’s five model changes are the pole count, encoder ratio, sensor type, beta and resistance. The encoder offset still needs individual calibration. Its inherited 13S, 40/39 V cutoff, 100 A motor and +60/−20 A battery settings are unverified for other bikes. Check battery and BMS specifications, motor and sensor before using any settings. Never import the M600 36 V files. The app shows voltage and cadence without converting mV to rider power.

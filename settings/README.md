# Controller settings

[SMPL Bike](../README.md) · **EN** · [RU](README.ru.md)

| Controller | Download or compare | Status |
| --- | --- | --- |
| Simple M600 · CAN · VESC 6.06 · 36 V, 10S | [Three partial XML files](M600/36V-10S/README.md) · [All fields in CSV](M600/36V-10S/settings.csv) | Extracted from a working setup. Check battery limits and temperature sensor separately. |
| Simple M560 · analogue | [Original settings and model notes](M560/README.md) | No transferable ride profile. |

These files belong to VESC Tool. SMPL Bike’s controller backup format and the app’s ZIP backup serve different purposes. Installing SMPL Bike makes no changes to the controller.

## Switching between 36 V and 48 V

The 36 V example is for 10S only. At 41 V, [SMPL Bike 0.9.113](../android/app/src/main/java/com/amidexe/smplbike/VescProfileSession.kt) can accept either complete 10S or 13S profile with the [default thresholds](../android/app/src/main/java/com/amidexe/smplbike/BatteryProfiles.kt). Identify the pack by its label and series count. Verify full charge voltage, BMS limits and compatibility of the entire bike before connecting a different pack.

Power down before a physical swap. Use one pack at a time. On supported controllers, selecting a pack in **Settings → Service → Battery** leaves the controller unchanged until you choose **Apply profile**. With the bike stationary and the workout ended, apply the matching profile and verify the settings read back from the controller before riding. This does not change the controller’s input voltage limits.

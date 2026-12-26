# SMPL Bike 0.9.113 · Android app

[SMPL Bike](../README.md) · **EN** · [RU](README.ru.md)

[Download the signed APK](SMPLBike-0.9.113.apk?raw=1) · [Build from source](../android/README.md#build-from-source) · [Verification](../docs/verification.md)

**Android 12 or later** · 4,359,802 bytes · `com.amidexe.smplbike` · Version code 134

Open the downloaded APK on your phone. If Android asks for permission to install apps from this source, check where you downloaded the file. You can revoke that permission after installation. Future releases use the same signing certificate. Install those APKs over this app to update it manually.

## Move your data

A copy of SMPL Bike with a different package ID can stay on your phone. Each app has its own storage. Keep the old installation until you have checked the transfer.

1. Finish any workout or controller operation and turn off demo mode. In the previous app, open **Settings → Backups → Save ZIP backup**. Save the file outside the app directory.
2. Install this APK. If it already contains data, save a separate backup first. Open **Settings → Backups → Restore from ZIP**, choose the file from step 1 and confirm.
3. Check your bikes, profiles, workout dates and charts. Import updates portable preferences and bike profiles. It merges saved workouts and skips entries with matching IDs.
4. Select the controller and heart rate sensor again. Grant Bluetooth and, if needed, Health Connect permissions. Set up your service PIN, bike photos and sync again. Enable automatic workout export in only one app.

The local history retains each workout’s export status. Health Connect records remain associated with the app that wrote them. Manually exporting the same workout from another installation may create duplicates.

**Keep the ZIP private.** It may contain heart rate data, ride details and the bike’s Bluetooth address. Avoid attaching it to a public issue. Back up the controller’s Motor and App settings separately in VESC Tool.

## Verify the download

Compare the APK’s SHA-256 with the [repository checksums](../SHA256SUMS). To check the signing certificate, use `apksigner` from Android SDK Build Tools.

```sh
apksigner verify --verbose --print-certs SMPLBike-0.9.113.apk
```

| Item | SHA-256 |
| --- | --- |
| APK file | `6cb43228719904fda0d6730e827835336c3b17a2e3a50146edf5947d33560f3b` |
| Signing certificate | `16a21b8515d943b57b4fb81fdeb86093e2192c70ce50cf7560bef323d3475971` |

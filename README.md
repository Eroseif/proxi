# PROXI

Offline nearby messaging for Android (BLE + Wi-Fi Aware + Wi-Fi Direct). No server, SIM, phone number or internet needed.

**Current state: Milestone 1 (foundation) + Milestone 2 (wireless proof of concept).**
Nothing is marked "tested" until it has been run on real phones.

## What is in this build
- Dark Compose UI, 4-tab navigation (Nearby / Messages / Groups / Settings)
- Profile (name required, age + picture optional, visibility switches), stored in Room; picture kept in private storage
- Random installation ID (DataStore), no hardware identifiers
- Settings -> **Wireless diagnostics**: runtime capability check, BLE advertise/scan with rotating 8-byte IDs plus a GATT test message, Wi-Fi Direct discovery/connect/socket round trip, Wi-Fi Aware publish/subscribe test messages, and a shareable log

## Build with GitHub Actions
1. Create a GitHub repo called `PROXI` and push this folder to `main`.
2. Open the **Actions** tab -> "Build PROXI APK". When green, download the `PROXI-debug-apk` artifact and install it.
3. Signed release (optional): add repo secrets `PROXI_KEYSTORE_BASE64` (base64 of your .jks), `PROXI_KEYSTORE_PASSWORD`, `PROXI_KEY_ALIAS`, `PROXI_KEY_PASSWORD`. The workflow then also uploads `PROXI-release-apk`.

Local: open in Android Studio (JDK 17), or run `gradle assembleDebug` with Gradle 8.10+.

## Two-phone test plan (Milestone 2)
Install on both phones, create a profile, Settings -> Wireless diagnostics -> Grant permissions, then on BOTH phones:
1. **BLE**: Start on both. Each should list the other as a peer. Tap "Send test" on one; the other logs "BLE received".
2. **Wi-Fi Direct**: Start on both, wait for the peer to appear, tap "Connect" on one and accept the invitation on the other. Expect "round trip OK".
3. **Wi-Fi Aware** (only if both report supported): Start on both. Expect "found peer" and a delivered/ACK message.
4. Tap **Share log** on each phone and send me both logs, plus the phone models and Android versions.
Android 10-12: Location must be switched on. Turn Wi-Fi on for Direct/Aware.

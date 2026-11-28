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

## Milestone 4 (private text messaging over the Bluetooth link)
- Nearby tab lists people automatically; tap a person to chat. Messages tab lists conversations (unread count, delete with confirmation).
- Messages are saved first, then delivered when the other phone is nearby. "Delivered" appears only after the other phone confirms it stored the message. There are no read receipts.
- Long-press a message: Copy, Delete for me. Duplicates are ignored by message ID.
- Limits for now: both phones must have PROXI open; messages are NOT yet encrypted or authenticated (Milestone 8); about 380 bytes of text per message over Bluetooth.
- Upgrading from the first builds resets the local database once (profile must be re-entered).

## Milestone 6 (pictures over the Bluetooth link)
- In a chat, tap the picture icon, choose a photo, preview it, then Send or Cancel.
- Pictures are resized (max 1024 px) and compressed, sent in 400-byte numbered chunks, resumed from the receiver's progress if the link drops, and verified with SHA-256 before they are shown. Expect roughly 5-20 seconds per picture over Bluetooth.
- Tap a picture to open it full screen; "Save to gallery" copies it to Pictures/PROXI. Received pictures otherwise stay in private app storage and are removed when you delete the conversation or message.

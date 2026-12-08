# PROXI: technical documentation (version 1.0.0-beta)

PROXI is a native Android app (Kotlin, Jetpack Compose, MVVM, Room, DataStore). It lets people who are physically near each other chat without internet, phone numbers, accounts or any server.

## 1. Code map (`app/src/main/java/app/proxi`)
| Package | Purpose |
|---|---|
| `ui` | Screens: profile, Nearby, Messages, chat, groups, settings, appearance, game screen; theme and wallpapers |
| `data` | Room database (profile, contacts, messages, groups, members, outbox), settings store, identity |
| `crypto` | Identity keys, message sealing, file encryption |
| `wireless` | `NearbyManager` (brain), `BleEngine` (Bluetooth LE), `LanEngine` (Wi-Fi), `GroupManager`, `GameManager`, notifications, background service |
| `games` | The eight games and their shared framework |
| `translate` | Manual translation with ML Kit |

## 2. Finding people
- **Bluetooth LE:** each phone advertises the service UUID plus a random 6-byte token that rotates every 15 minutes (no MAC address or hardware ID). Scanners connect over GATT and read a small profile: stable ID, name, optional age, public key, picture fingerprint and the L2CAP channel number.
- **Wi-Fi:** phones on the same Wi-Fi network (router, café, or one phone's hotspot) announce `_proxi._tcp` with Android NSD (mDNS). The announcement holds the same profile data. Everything then travels over TCP.
- Both lists are merged: one person appears once, marked "On your Wi-Fi" and/or with a Bluetooth distance label.
- **Wi-Fi Direct:** phones announce themselves with Wi-Fi P2P service discovery; when something is waiting for a phone that is only reachable that way, PROXI forms a direct Wi-Fi link (no router or hotspot). See docs/WIRELESS_ARCHITECTURE.md. **Wi-Fi Aware** is implemented as an optional extra on phones that support it (tried before Wi-Fi Direct because it needs no invitation). Capabilities are detected and shown in Settings, Wireless diagnostics.
- **Range:** not guaranteed. Targets from the spec (10-20 m Bluetooth, 20-40 m Wi-Fi indoors) must be measured per phone model with the test checklist.

## 3. Moving data
All traffic is a stream of encrypted frames; the transport only decides how bytes travel.
| Content | Bluetooth | Wi-Fi |
|---|---|---|
| Small frames (text, receipts, invitations, deletes) | GATT write with acknowledgement | TCP: length + frame, 1 = stored |
| Pictures, voice, profile pictures, group control data | L2CAP channel (fast), else GATT chunks of 400 bytes | TCP stream |
| Games | L2CAP channel | TCP stream |

Rules: Wi-Fi is preferred, Bluetooth is the fallback; one link operation at a time; messages are stored first and delivered when the person is reachable; a message is "Delivered" only after the other phone acknowledges it has stored it; duplicates are ignored by message ID; transfers resume from the receiver's reported offset and are verified with SHA-256.

## 4. Security
- Each phone creates a P-256 identity key on first launch. The private key is encrypted with a key held in the Android Keystore. A person's ID is the first 128 bits of SHA-256 of the public key, so an ID cannot be claimed without its key (checked on every profile).
- Every message is sealed to the recipient: ephemeral ECDH + identity ECDH, HKDF-SHA256, AES-256-GCM, with sender and recipient IDs as authenticated data.
- Files are encrypted with a random AES-256-GCM key sent inside the sealed header; receivers check the SHA-256 before decrypting.
- Game packets use a per-game AES-256-GCM key (counter nonces).
- Groups: each message is sealed separately to every member's key, so a removed member cannot read anything sent afterwards (no shared key to rotate). Only the administrator changes membership; updates carry a version number.
- Only standard platform primitives are used; no custom algorithms. **No independent security review has been done.** There is no double ratchet: later theft of a phone's long-term key would expose messages sent to it.
- The Wi-Fi port and Bluetooth services accept connections from anyone nearby; unauthenticated or malformed frames are rejected.

## 5. Storage
Room database (`proxi.db`) with migrations; pictures, voice and avatars in private app storage; the gallery is only written when the user taps "Save". Deleting a conversation removes its messages and files. Settings are in DataStore.

## 6. Permissions and why
Bluetooth scan, advertise and connect; nearby Wi-Fi devices; location on Android 10-12 only (needed by the system for scanning); microphone (voice, asked on first use); notifications; foreground service (optional Background mode); battery-optimisation exemption (optional); internet and Wi-Fi multicast (local Wi-Fi connections and translation language packs). No contacts, SMS, call log or phone state.

## 7. Background and battery
Discovery runs while the app is open. Background mode (default on) starts a foreground service with a permanent notification so messages can arrive with the app closed. Some manufacturers still stop background apps; the user can exempt PROXI from battery limits. Measured battery use: see the test checklist.

## 8. Groups, translation, games
- Groups: invitation with preview, join/decline/block, leave, delete history, administration, succession (earliest member becomes administrator). Messages reach a member when the sender's phone is near theirs; there is no relaying through other members and no history for new members.
- Translation: manual, one message at a time, on the phone (ML Kit); internet only to download a language pack once.
- Games: Pong, Air Hockey, Space Battle, Tank Battle, Pool, Rock Paper Scissors, Chess, Bomberman. The inviting phone simulates, the other sends controls and draws snapshots.

## 9. Known gaps against the original specification
- Wi-Fi Direct and Wi-Fi Aware are implemented but not yet verified on real phones.
- Group profile pictures and group pictures set by the administrator; groups discoverable by people who were not invited.
- Group read receipts; forwarding of group messages through other members.
- Message text limit of about 200 bytes per message (pictures and voice are not limited this way).
- Background discovery quality depends on the phone maker.
- Real-range, battery and multi-phone group results still need measuring with the test checklist.

## 10. Build
See `docs/BUILD_AND_RELEASE.md`. Minimum Android 10 (API 29), target 35, 64-bit only.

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

## Faster pictures (L2CAP fast channel)
Each phone now opens a Bluetooth LE L2CAP data channel (Android 10+) and shares its channel number in the profile it gives nearby phones. Pictures go over that channel in one stream (typically 10x or more faster than GATT writes), with resume and SHA-256 verification. If the fast channel is unavailable or fails, PROXI falls back to the slower GATT chunk path automatically. The log says which path was used.

## Milestone 7 (voice messages)
- Hold the microphone button (shown when the message box is empty) to record, release to send, slide left and release to cancel. Recording stops and sends automatically at 30 seconds; very short taps are discarded.
- Recorded as mono Opus (Ogg) at 24 kbit/s where the phone supports it (AAC otherwise), so a 30 s message is under 100 KB and uses the same fast channel, resume and SHA-256 verification as pictures.
- Tap play/pause on a voice bubble; one message plays at a time. The microphone permission is asked the first time you hold the button.

## Notifications and background mode
- Local notifications for incoming private messages, pictures and voice messages (no push server). Tapping one opens that chat. No notification while you are looking at that chat.
- Settings -> Notifications: on/off, sound, vibration (independent), and an optional Background mode (foreground service with a small permanent notification) that keeps receiving while the app is closed. Off by default; uses more battery.
- Android 13+ asks for the notification permission once; the app works without it.

## Milestone 8 (end-to-end encryption)
- Each phone creates a P-256 identity key on first launch (private key stored encrypted by an Android Keystore key). A person's ID is the hash of their public key, so nobody can claim an ID without the matching key.
- Every text message and every file key is sealed to the recipient with ECDH (ephemeral + identity keys) -> HKDF-SHA256 -> AES-256-GCM. Pictures and voice are encrypted as a separate blob (random AES-256-GCM key) and verified by SHA-256 before decryption. Plain, unauthenticated frames are refused.
- The lock icon in a chat shows both codes (fingerprints) to compare in person.
- Limits: no double ratchet / forward secrecy against later theft of a long-term key; messages are limited to about 200 bytes of text over Bluetooth; upgrading creates a NEW identity, so chats from older builds cannot be continued (delete them).
- This implementation has not had an independent security review.

## Milestone 10 (extras)
- **Invisible mode** (Settings -> Privacy): stops advertising and closes the servers, so nobody new can find you; you can still scan and message people you have chatted with.
- **Block / unblock**: chat menu -> Block user. Blocked people vanish from Nearby, their messages are refused, and nothing is sent to them. Unblock in Settings -> Privacy.
- **Favourites**: star in a chat; favourites sort first in Nearby and Messages.
- **Search**: Messages tab searches conversation names and message text on this phone.
- **Delete for everyone**: long-press your delivered message. It is removed on your phone only after the other phone acknowledges the request; until then it shows as pending. Only the sender can delete their own messages.
- **Clear message history** (Settings -> Privacy): deletes all messages and media on this phone.

## Milestone 9 (manual translation)
- Long-press a text message -> Translate. The language is detected, the message is translated into your chosen language and shown in a bottom pop-up ("French -> English", the translation, and a Close Translation button). The original message is never changed, only that one message is translated, and nothing is ever translated automatically.
- Settings -> Translation: enable/disable and choose your language (remembered).
- Runs on the phone with Google ML Kit. Internet is needed only the first time a language is used (language pack download, about 30 MB); the app says so clearly when offline. Message text is never sent to a server. This is the only feature that uses the INTERNET permission.

## Milestone 5 part 1 (groups: text)
- Groups tab: create a group (name, description, preview on/off), invite people who are nearby, search groups.
- An invitation shows name, description, administrator, members and (if allowed) the last messages. Viewing it never makes you a member; **Join Group**, **Leave / Decline** or **Block Group** decide.
- Group chat is text only for now (pictures and voice in groups come in part 2): sender names, times, "Delivered to X of Y", copy / translate / delete for me.
- Administration: edit name/description/preview, invite, remove members, transfer administrator, close the group. If the administrator leaves, the member who joined earliest becomes administrator.
- Leave, block and "delete history from my device" are separate. Blocked groups are listed in Settings -> Privacy.
- Encryption: every group message is sealed separately to each member's key, so removed members cannot read anything sent afterwards (there is no shared group key to rotate).
- Limits: a message only reaches a member when the sender's phone is near theirs (no relaying through other members yet); invited people cannot fetch older history after joining; no group picture yet.

## Version 0.2.0 changes
- **Two ticks** on your messages: one grey tick = delivered to their phone, two blue ticks = they opened the chat and read it. Turn off sending receipts in Settings -> Privacy. Private chats only (groups show "Delivered to X of Y").
- **Profile pictures**: tap anyone's picture (Nearby, Messages, chat header) to see their profile: picture, name and age, only what they chose to share. Pictures travel as a small 256 px copy, encrypted, requested once per change.
- **Background mode is now on by default** with a button to exempt PROXI from battery limits (Settings -> Notifications). Messages and notifications arrive while the app is closed, as long as the phones are within Bluetooth range.
- **Emoji picker** (Smileys, People, Hearts, Gestures, Objects) in private and group chats.
- **Smaller APK**: code shrinking and resource shrinking in every build, 64-bit (arm64) only.

## Version 0.3.0: appearance, profile circles, games
- **Settings -> Appearance**: dark or light theme; colours of sent and received bubbles (14 colours each, text colour adapts automatically); chat wallpaper: 7 built-in wallpapers drawn in code (no image files, no extra size) or a photo from your gallery (resized, kept on this phone).
- **Profile circles** sit beside received messages (private and group chats) and in every list; tap one to open that person's profile, with or without a picture.
- **Games** (controller icon in a private chat, left of the star): Pong, Air Hockey, Space Battle, Tank Battle. The person you invite gets a Play / Decline prompt. Games run over the fast Bluetooth channel (both phones nearby), the inviting phone runs the game, and every packet is encrypted and authenticated with a per-game key. Chess and Bomberman are planned for the next build.

## Version 0.4.0: Wi-Fi transport and keyboard fix
- **Wi-Fi** now works next to Bluetooth. Phones on the same Wi-Fi network (a router, a café, or the hotspot of one phone) find each other with mDNS and talk over TCP, with the same end-to-end encrypted frames. People appear in Nearby even with Bluetooth off ("On your Wi-Fi"), messages, pictures, voice, read receipts and games all use Wi-Fi when available and fall back to Bluetooth.
- Wi-Fi is much faster than Bluetooth and does not need the fast Bluetooth channel, so games now start on any two phones sharing a network.
- No router? Turn on the hotspot on one phone (mobile data not needed) and join it with the other. Wi-Fi Direct / Wi-Fi Aware (no network at all) is the next step.
- Invisible mode also stops Wi-Fi announcements. The INTERNET permission is used for these local connections (nothing goes to any server).
- Fixed the message box jumping to the top of the screen when the keyboard opens (seen on a Pixel).

## Refresh nearby users
The Nearby tab has a refresh button (top right) and a loading circle. Refresh restarts the Bluetooth scan and the Wi-Fi search, clears the list and looks again. The circle also shows during the first search when nobody has been found yet.

## Keyboard fix (v0.4.1)
The activity now declares `windowSoftInputMode="adjustResize"`. Without it some phones (seen on a Pixel) also slide the whole window up when the keyboard opens, on top of the app lifting the message box, which pushed the chat header off the top of the screen and left the message box floating in the middle.

## More games (v0.5.0)
- **Pool** (8-ball for two): drag back from the white ball to aim and set power, lift to shoot. Pot your colour (host red, guest yellow) to keep shooting; pot the black last to win; scratching passes the turn.
- **Rock Paper Scissors**: first to 3 rounds. Choices are hidden until both players have picked.
- **Chess**: legal moves only, check, checkmate, stalemate (draw), castling, en passant and promotion to a queen. Tap a piece, then tap its destination. The host plays white; the guest sees the board from black's side.
- Every game now has a small logo drawn in code (no image files), shown in the game list, the invitation and the game screen.

## Bomberman (v0.5.1)
Maze with solid walls and soft blocks. Move with the stick, drop bombs with the button (two at a time, 2.4 s fuse, blast 2 cells in a cross). Bombs set off other bombs. Last player standing wins; both caught at once is a draw.

## Finding people on Wi-Fi without multicast (v1.0.1)
Many routers block mDNS (the announcement method) between phones, so phones on the same Wi-Fi did not see each other unless Bluetooth was on. PROXI now also asks every address on the local network directly (a fixed port, about 250 addresses, a few seconds) at start, on every refresh, and every 40 seconds. Wi-Fi sockets are also tied to the Wi-Fi network, so it works when the phone's default network is mobile data because the Wi-Fi has no internet. Bluetooth and Wi-Fi run side by side; either one alone is enough.

## Hotspot mode (v1.0.2)
Settings -> Wi-Fi hotspot mode. For places with no network at all: one phone starts a local-only hotspot from inside PROXI (name and password shown), the other phone joins it with that name and password (Android 10+; Android asks to confirm). No SIM, data or internet needed. The phone that hosts the hotspot now also finds the phone that joined (each phone that is asked "who are you?" asks back). The phone's normal Android hotspot works too.

## Bluetooth prompt (v1.0.3)
When the app starts (after the permissions screen) and Bluetooth is off, Android's "Turn on Bluetooth?" dialog is shown once per launch. If you decline, Wi-Fi discovery keeps working, and the Nearby tab shows a "Turn on Bluetooth" button.

## Wi-Fi Direct (v1.1.0-beta)
PROXI now finds other PROXI phones with Wi-Fi Direct service discovery and forms a direct Wi-Fi link when needed, with no router, hotspot or shared network. Android shows an invitation on the other phone. Wi-Fi Aware is not implemented yet. See docs/WIRELESS_ARCHITECTURE.md.

## Wi-Fi Aware (v1.2.0-beta)
Optional extra for phones that support it: discovery with no router and no invitation prompt, then a private data path for the normal encrypted transport. Tried before Wi-Fi Direct. Not yet verified on real phones.

## Group pictures and voice (v1.3.0-beta)
Groups can now carry pictures and voice messages (30 s). The file is encrypted once; every other member gets their own hidden encrypted copy, delivered when that member is reachable and counted in "Delivered to X of Y". Receivers accept it only from a joined member of a group they are in. Deleting history removes the group's saved files. Also new: a crash reporter (a report is saved if the app closes unexpectedly and the app offers to share it on the next start) and a fix for a repeated-entry crash in the Nearby list.

## Stability pass (v1.3.1-beta)
Every background thread now runs inside a guard that cannot take the whole app down, coroutine scopes have exception handlers, frame and peer-list handlers catch their own errors, the logo is tinted so it is visible in the light theme, and the start-up screen shows the logo.

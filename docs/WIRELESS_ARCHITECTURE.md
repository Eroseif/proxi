# PROXI: wireless architecture and correction plan

Status: written from the code, **not yet verified on real phones**. Section 6 holds the test table; every result is "not tested" until someone runs it.

## 1. What the code does today (inspection)
| Layer | Technology | Needs a router / shared network? | Needs internet? |
|---|---|---|---|
| Discovery | Bluetooth LE advertise + scan (rotating 6-byte token) | No | No |
| Discovery | Wi-Fi Direct service discovery | No | No |
| Discovery | Wi-Fi Aware publish/subscribe (phones that support it) | No | No |
| Discovery | mDNS (NSD) and a direct address check on the local IP network | **Yes: both phones must be on one network** (router, hotspot) | No |
| Small messages | BLE GATT write, or TCP over an IP link | BLE no; TCP yes (any IP link, including a Wi-Fi Direct group) | No |
| Pictures, voice, games | BLE L2CAP channel, or TCP over an IP link | same as above | No |
| Translation | ML Kit language pack download | n/a | Only to download a pack |

## 2. Why it appeared to need a shared Wi-Fi network
The Wi-Fi transport added earlier (`LanEngine`) only knows how to talk over an existing IP network: it announces with mDNS, checks addresses on the subnet, and opens TCP sockets. Two phones with no shared network have no IP link, so that transport had nothing to run on. Bluetooth never depended on a network, but it was the only transport that worked in that case, and some phones lack the fast Bluetooth channel, so games and large transfers were limited. The Wi-Fi Direct and Wi-Fi Aware transports the specification requires did not exist.

## 3. What already works (kept unchanged)
Bluetooth discovery and messaging with no network; encryption; database; groups; pictures; voice; games (logic and drawing); translation; notifications; search; blocking; favourites; deletion; settings.

## 4. Internet and router dependencies found
- `INTERNET` permission: needed by Android for any TCP socket, including local ones. Nothing is sent to the internet except the one-time ML Kit language-pack download used by translation.
- mDNS / network check: need a shared IP network (kept only as an optional extra transport).
- Hotspot mode screen: optional helper, never required.
- No central server, push service or cloud API exists anywhere in the code.

## 5. Correction plan and status
1. BLE discovery: working; verify on real phones.
2. **Wi-Fi Direct (this stage):** `DirectEngine` registers a P2P DNS-SD service (`_proxi._tcp`, with ID and name), discovers other PROXI phones, and connects with `WifiP2pManager.connect` when a message, file or game is waiting for a phone that is only reachable this way. The group owner is the phone with the smaller ID. When the group forms, `LanEngine` checks the group's addresses and the normal encrypted transport takes over. The link closes after 4 idle minutes. Android shows an invitation to the other phone's user; this cannot be skipped by an app.
3. **Wi-Fi Aware (implemented, optional):** `AwareTransport` publishes and subscribes to service `proxi` (ID and name), and, when something is waiting for a phone seen that way, the phone with the data asks for a data path with a random passphrase; both request the Aware network and the initiator connects to the responder's TCP port. Needs no invitation. Only on phones with `FEATURE_WIFI_AWARE` (many lack it); it is tried first, Wi-Fi Direct second.
4. Unified connection manager: `NearbyManager` chooses per message: Wi-Fi link if any (LAN, hotspot or Wi-Fi Direct group), else fast Bluetooth, else Bluetooth GATT; queues locally; resumes transfers; ignores duplicates.
5. Real-device tests A-H below.
6. Group, picture, voice and game paths reuse the same transport, so they follow once step 2-5 are verified.
7. Audit: section 4.

## 6. Real-device test results (fill in)
| Test | What | Result |
|---|---|---|
| A | Bluetooth only: data off, no router; discover and exchange text | not tested |
| B | Wi-Fi Direct: no router, no hotspot; discover, connect, message | not tested |
| C | Pictures over Wi-Fi Direct; Bluetooth fallback | not tested |
| D | Voice: 30 s limit, playback, interrupted transfer | not tested |
| E | Games between two phones, no router | not tested |
| F | Groups: create, invite, join, decline, leave, block, messages, media | not tested |
| G | Out of range and back: reconnect, queue, no duplicates | not tested |
| H | Everything offline; translation separately online | not tested |

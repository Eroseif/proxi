# PROXI: real-device test checklist

The specification says a feature is not finished until it has been tested on real phones. Test with at least two phones (ideally different makes). Tick each line only after you have seen it work. Write the phone models and Android versions at the top.

Phones: ____________________  ____________________

## Discovery and connection
- [ ] Nearby shows the other phone over Bluetooth (Wi-Fi off)
- [ ] Nearby shows the other phone over Wi-Fi (same network or hotspot, Bluetooth off)
- [ ] Refresh button finds people again; spinner shows while looking
- [ ] A phone that leaves range disappears; reappears when back
- [ ] Invisible mode hides this phone; existing chats still work
- [ ] Profile picture and age appear only if shared; tapping a circle opens the profile (with and without a picture)
- [ ] Range test (record metres): Bluetooth ____ indoors ____ open; Wi-Fi ____ indoors ____ open

## Private messages
- [ ] Text both ways, emoji picker, unread counts
- [ ] One tick when delivered, two blue ticks when read; read receipts off removes them
- [ ] Message sent while the other phone is away is delivered when it returns (no duplicate)
- [ ] Delete for me; delete for everyone (also while the other phone is away: shows pending)
- [ ] Delete whole conversation (confirmation text; other phone keeps its copy)
- [ ] Favourite, block/unblock, search messages
- [ ] Long-press: Copy, Translate (online), Delete

## Pictures and voice
- [ ] Picture: pick, preview, cancel, send, progress, view full screen, save to gallery
- [ ] Picture transfer interrupted (switch Bluetooth/Wi-Fi off briefly) resumes and completes
- [ ] Voice: hold to record, release to send, slide to cancel, auto-stop at 30 s
- [ ] Voice plays back with progress; duration shown

## Groups
- [ ] Create group, invite a nearby person, invitation shows preview, Join / Decline / Block
- [ ] Group text with 3 phones: "Delivered to X of Y", sender names
- [ ] Admin: rename, add, remove, make admin, close group
- [ ] Admin leaves: earliest member becomes admin
- [ ] Leave, delete history, block group are separate actions; unblock in Settings, Privacy

## Security
- [ ] Both phones show matching codes in the chat lock dialog
- [ ] A message cannot be read from another PROXI phone that is not the recipient
- [ ] Removed group member does not receive later messages

## Notifications and background
- [ ] Notification arrives with the app closed (Background mode on, battery limits allowed)
- [ ] Sound only / vibration only / silent behave as set; tapping opens the chat
- [ ] Notification permission denied: app still works

## Settings and look
- [ ] Appearance: dark/light, both bubble colours, built-in wallpapers, photo wallpaper
- [ ] Keyboard does not move the message box to the top (Pixel and other phones)
- [ ] Translation on/off, target language, offline message when pack missing

## Games (both phones on one Wi-Fi, then repeat over fast Bluetooth if available)
- [ ] Pong  - [ ] Air Hockey  - [ ] Space Battle  - [ ] Tank Battle
- [ ] Pool  - [ ] Rock Paper Scissors  - [ ] Chess (check, mate, castling, en passant)  - [ ] Bomberman
- [ ] Invitation, decline, quit and rematch work; games feel playable (note lag: ________)

## Battery and permissions
- [ ] Battery use after 1 hour in Background mode: ____ %
- [ ] Permission screen at first launch; denying then re-allowing works
- [ ] Works on Android 10, 12, 13+ (list versions tested): ____________________

## Offline networking acceptance tests (from the correction specification)
Run with mobile data off, no router and no hotspot, unless the test says otherwise.
- [ ] A Bluetooth only: discover, exchange private text
- [ ] B Wi-Fi Direct: Bluetooth off, Wi-Fi on; the other phone appears as "Wi-Fi Direct"; send a message; accept the invitation on the other phone; message arrives
- [ ] C Picture over Wi-Fi Direct (log shows "over Wi-Fi"); Bluetooth fallback when Wi-Fi Direct is unavailable
- [ ] D Voice: 30 s auto-stop, playback, interrupted transfer resumes
- [ ] E Start a game with no router (via Wi-Fi Direct or fast Bluetooth); both phones show the same result
- [ ] F Group: create, invite, join, decline, leave, block, text and media
- [ ] G Move out of range and back: queued messages arrive once
- [ ] H Everything except translation works with no internet

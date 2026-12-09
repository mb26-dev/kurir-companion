## Kurir Companion v0.3.7 – battery fix, part 2

### Fixes
- **Shop app is closed after every sync** – Lazada ignores the audio focus and Android 14+ no longer lets an app end another app's background process, so 0.3.6 was not enough: Lazada kept a muted player and its audio wakelock running and the tablet never slept. The companion now removes the shop app from the recent apps after each sync (this ends its processes), then returns to the home screen and turns the screen off.
- The sync log shows whether the shop app was closed (`Recents: Lazada closed`).

All changes of 0.3.6 are included.

### Install
The app offers the update itself (notification and *App update → Install*). Or download `kurir-companion.apk` below and install it over the old version.

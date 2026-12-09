## Kurir Companion v0.3.6 – battery fix

### Fixes
- **Tablet sleeps again after a sync** – shop apps can leave a muted video or live stream playing in the background. Lazada then kept an audio wakelock for hours, so the tablet never went to sleep and the battery drained overnight. After every sync the companion now takes the audio focus for a moment (the shop app pauses its player) and closes the shop app's background process.
- New permission `KILL_BACKGROUND_PROCESSES` (granted automatically, no prompt).

### Install
The app offers the update itself (notification and *App update → Install*). Or download `kurir-companion.apk` below and install it over the old version.

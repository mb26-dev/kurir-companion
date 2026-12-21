## Kurir Companion v0.6.1 – battery

### 🐛 Fixes
- **No syncs on a low battery** – below 30 % and not on the charger, scheduled syncs are skipped (reported to Home Assistant as `skipped`, `battery low`). A sync you start with `force: true` still runs.
- **Screen off after back-to-back syncs** – when a Shopee sync followed a Lazada sync right away, the screen that was still going off counted as "in use". The second sync then left the screen on. A screen that is going off after the app's own lock now counts as off.
- **Shop app still playing** – after closing the shop app the app checks whether audio is still playing, closes the shop app once more and reports `audio_after_sync` to Home Assistant when it keeps playing.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.

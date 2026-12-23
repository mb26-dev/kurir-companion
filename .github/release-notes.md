## Kurir Companion v0.6.2 – who wakes the tablet

### ✨ New
- **Screen-on log** – every time the screen turns on, the app notes the time, whether a Kurir sync caused it, and which app came to the front. The last 12 entries are in the `screen_on` attribute of `sensor.kurir_companion_<device>`, so you can see in Home Assistant what wakes the tablet.
- **`log` command** – `kurir_companion_command` with `command: log` sends the app's event log as the event `kurir_companion_log`.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
